import { createHash } from 'node:crypto';
import { z } from 'zod';

export const weeklyNotionPath = '/phone/notion/weekly';
const dashboardId = '42ad710e405a810eacb9cf47c7bde577';
const normalId = value => typeof value === 'string' ? value.replaceAll('-', '').toLowerCase() : '';
const digest = value => createHash('sha256').update(value).digest('hex');
const isoDay = value => value.toISOString().slice(0, 10);
function monday(value) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(value ?? '')) return false;
  const date = new Date(`${value}T00:00:00Z`);
  return Number.isFinite(date.getTime()) && isoDay(date) === value && date.getUTCDay() === 1;
}
const goalMinutes = z.number().int().min(5).max(1200);
const loggedMinutes = z.number().int().min(0).max(7 * 24 * 60);
const count = z.number().int().min(0).max(10_000);
const schema = z.object({
  week: z.string().refine(monday),
  confirmed: z.literal(true),
  baseVersion: z.string().regex(/^[a-f0-9]{64}$/),
  summary: z.object({
    focus: z.object({ goalMinutes, completedMinutes: loggedMinutes }).strict().optional(),
    routines: z.object({ completed: count, possible: count }).strict()
      .refine(value => value.completed <= value.possible).optional(),
    review: z.enum(['no_records', 'all_done', 'shorten_one', 'restart_one']).optional(),
  }).strict().refine(value => Object.keys(value).length > 0),
}).strict();

function render(week, { focus, routines, review }) {
  const sunday = new Date(`${week}T00:00:00Z`);
  sunday.setUTCDate(sunday.getUTCDate() + 6);
  const lines = [`미루 주간 요약 · ${week}`, `${week} ~ ${isoDay(sunday)}`];
  if (focus) lines.push(`주간 집중 목표 · ${focus.goalMinutes}분 중 ${focus.completedMinutes}분`);
  if (routines) lines.push(routines.possible === 0 ? '루틴 완료율 · 집계할 루틴이 없어요.'
    : `루틴 완료율 · ${routines.completed}/${routines.possible}회 (${Math.floor(100 * routines.completed / routines.possible)}%)`);
  if (review) lines.push('루틴 회고 · ' + {
    no_records: '이번 주에 돌아볼 루틴 기록이 없어요.',
    all_done: '집계한 루틴을 모두 마쳤어요.',
    shorten_one: '다음 주에는 부담된 루틴 한 가지를 10분으로 줄여 보세요.',
    restart_one: '놓친 날 뒤에는 가능한 루틴 한 가지부터 다시 시작해 보세요.',
  }[review]);
  return lines.join('\n');
}

export class NotionWeeklyError extends Error {
  constructor(status, code) { super(code); this.status = status; }
}

export function notionWeeklyRoute({ config, checkpoint, fetcher = fetch }) {
  const blockId = normalId(config?.blockId);
  const ready = config?.enabled === true && typeof config.token === 'string' && config.token.trim() !== '' &&
    /^[a-f0-9]{32}$/.test(blockId) && blockId !== dashboardId && monday(config.week);
  let pending = Promise.resolve();
  const fail = (status, code) => { throw new NotionWeeklyError(status, code); };
  async function readBlock() {
    let block;
    try { block = await request('GET'); }
    catch { fail(503, 'notion_read_unavailable'); }
    const span = block?.paragraph?.rich_text?.[0];
    const text = span?.text?.content;
    if (block?.object !== 'block' || normalId(block.id) !== blockId || block.type !== 'paragraph' ||
        block.parent?.type !== 'page_id' || normalId(block.parent.page_id) !== dashboardId ||
        block.has_children !== false || block.archived || block.in_trash ||
        typeof block.last_edited_time !== 'string' || block.paragraph.rich_text.length !== 1 ||
        span?.type !== 'text' || span.text.link || typeof text !== 'string' ||
        text.split('\n', 1)[0] !== `미루 주간 요약 · ${config.week}`) {
      fail(409, 'notion_target_changed');
    }
    return { version: digest(JSON.stringify([blockId, block.last_edited_time, text])), contentHash: digest(text) };
  }
  async function request(method, body) {
    const response = await fetcher(`https://api.notion.com/v1/blocks/${blockId}`, {
      method, redirect: 'error', signal: AbortSignal.timeout(4_000),
      headers: { authorization: `Bearer ${config.token}`, 'notion-version': '2025-09-03', 'content-type': 'application/json' },
      body: body && JSON.stringify(body),
    });
    if (!response.ok) {
      if ([400, 401, 403, 404, 422].includes(response.status)) fail(503, 'notion_write_refused');
      fail(503, 'notion_unavailable');
    }
    return response.json();
  }
  async function dispatch(method, readBody) {
    if (!ready) fail(503, 'notion_disabled');
    const connection = await checkpoint();
    if (connection.disconnected) fail(403, 'notion_disconnected');
    if (method === 'DELETE') {
      await checkpoint({ ...connection, disconnected: true });
      return { state: 'disconnected' };
    }
    const parsed = method === 'PUT' ? schema.safeParse(await readBody()) : null;
    if (parsed && (!parsed.success || parsed.data.week !== config.week)) fail(422, 'invalid_weekly_summary');
    if (method !== 'GET' && method !== 'PUT') fail(405, 'method_not_allowed');
    const summary = parsed?.success ? parsed.data : null;
    const inflight = connection.pending;
    if (inflight && (inflight.week !== config.week || inflight.blockId !== blockId)) {
      fail(409, 'notion_pending_target_changed');
    }
    const current = await readBlock();
    if (inflight) {
      if (current.contentHash !== inflight.contentHash) {
        return { state: 'unknown', week: config.week, contentHash: inflight.contentHash };
      }
      await checkpoint({});
    }
    if (method === 'GET') return { state: inflight ? 'published' : 'ready', week: config.week, ...current };
    const text = render(summary.week, summary.summary);
    const contentHash = digest(text);
    if (current.contentHash === contentHash) return { state: 'published', week: config.week, ...current };
    if (summary.baseVersion !== current.version) fail(409, 'notion_revision_changed');
    await checkpoint({ pending: { blockId, week: config.week, contentHash } });
    try {
      await request('PATCH', { paragraph: { rich_text: [{ type: 'text', text: { content: text } }] } });
    } catch (error) {
      if (error instanceof NotionWeeklyError && error.message === 'notion_write_refused') {
        await checkpoint({});
        throw error;
      }
      return { state: 'unknown', week: config.week, contentHash };
    }
    try {
      const fresh = await readBlock();
      if (fresh.contentHash === contentHash) {
        await checkpoint({});
        return { state: 'published', week: config.week, ...fresh };
      }
    } catch {
      // Keep the checkpoint for a later read, including when saving the confirmation fails.
    }
    return { state: 'unknown', week: config.week, contentHash };
  }
  return (method, readBody) => {
    const work = pending.then(() => dispatch(method, readBody));
    pending = work.catch(() => {});
    return work;
  };
}
