import { open } from 'node:fs/promises';
import { z } from 'zod';

export const date = z.string().date();
const clockTime = () => z.string().regex(/^(?:[01][0-9]|2[0-3]):[0-5][0-9]$/);
export const time = clockTime();
const local = z.string().refine(value => value.length === 16 && value[10] === 'T' &&
  date.safeParse(value.slice(0, 10)).success && time.safeParse(value.slice(11)).success);
const title = z.string().trim().min(1).max(80).refine(value => !/\p{Cc}/u.test(value));
const id = z.string().min(1).max(128);
const row = z.object({ id, title, start: local, end: local, fixed: z.boolean() }).strict();
export const scheduleSnapshot = z.object({ version: z.literal(1), zone: z.literal('Asia/Seoul'),
  exportedAt: z.string().datetime(), schedules: z.array(row).max(1000) }).strict().superRefine((value, ctx) => {
  if (new Set(value.schedules.map(item => item.id)).size !== value.schedules.length ||
      value.schedules.some(item => span(item) <= 0 || span(item) >= 86_400_000)) {
    ctx.addIssue({ code: z.ZodIssueCode.custom, message: 'Invalid event identity or interval' });
  }
});
const stamp = value => Date.parse(`${value}Z`);
const span = item => stamp(item.end) - stamp(item.start);
const dayAfter = value => new Date(stamp(`${value}T00:00`) + 86_400_000).toISOString().slice(0, 10);

export async function readSnapshot(path) {
  const file = await open(path, 'r');
  try {
    const stat = await file.stat();
    if (!stat.isFile() || stat.size > 512_000) throw new Error('Unsupported snapshot file');
    const buffer = Buffer.alloc(512_001);
    let size = 0;
    while (size < buffer.length) {
      const { bytesRead } = await file.read(buffer, size, buffer.length - size, size);
      if (bytesRead === 0) break;
      size += bytesRead;
    }
    if (size > 512_000) throw new Error('Snapshot is too large');
    return scheduleSnapshot.parse(JSON.parse(new TextDecoder('utf-8', { fatal: true }).decode(buffer.subarray(0, size))));
  } finally { await file.close(); }
}

export function daySchedule(data, day) {
  const start = `${day}T00:00`;
  const stop = `${dayAfter(day)}T00:00`;
  return data.schedules.filter(item => item.start < stop && start < item.end).sort((a, b) => a.start.localeCompare(b.start));
}

// Export independent schemas so the generated MCP input has no property-level $ref.
export const proposalInput = { id: id.optional(), title: title.optional(), date, start: clockTime(), end: clockTime() };

export function preview(data, input) {
  const prior = data.schedules.find(item => item.id === input.id);
  if (input.id && !prior) return { allowed: false, reason: 'schedule_not_found' };
  if (prior?.fixed) return { allowed: false, reason: 'fixed_schedule' };
  if (!prior && !input.title) return { allowed: false, reason: 'title_required' };
  if (input.start === input.end) return { allowed: false, reason: 'identical_times' };
  const start = `${input.date}T${input.start}`;
  const end = `${input.end < input.start ? dayAfter(input.date) : input.date}T${input.end}`;
  const conflicts = data.schedules.filter(item => item.id !== input.id && item.start < end && start < item.end);
  if (conflicts.length) return { allowed: false, reason: 'overlap', conflicts };
  if (prior && prior.start === start && prior.end === end) return { allowed: false, reason: 'unchanged' };
  const phoneProposal = { ...(prior ? {} : { title: input.title }), date: input.date, start: input.start, end: input.end };
  return { allowed: true, before: prior ?? null, after: { title: prior?.title ?? input.title, start, end },
    phoneProposal, instruction: 'Open Miru and check this proposal against current schedules and routines before saving.' };
}
