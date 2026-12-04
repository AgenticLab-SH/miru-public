import assert from 'node:assert/strict';
import { randomBytes } from 'node:crypto';
import { once } from 'node:events';
import { mkdtemp, rmdir, unlink } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { test } from 'node:test';
import { oracleServer } from './oracle.mjs';
import { weeklyNotionPath } from './notion-weekly.mjs';

const week = '2026-11-30';
const blockId = '12345678-1010-4040-a123-000000000001';
const dashboardId = '42ad710e-405a-810e-acb9-cf47c7bde577';
const syntheticToken = 'synthetic-fixture-token';
function fakeNotion() {
  let text = `미루 주간 요약 · ${week}\n준비 중`;
  let edit = 0;
  return {
    calls: [],
    mode: 'normal',
    parent: dashboardId,
    text: () => text,
    edit(value) { text = value; edit++; },
    async fetch(url, { method, headers, body }) {
      assert.equal(url, 'https://api.notion.com/v1/blocks/' + blockId.replaceAll('-', ''));
      assert.equal(headers.authorization, 'Bearer ' + syntheticToken);
      this.calls.push(method);
      if (method === 'PATCH') {
        if (this.mode === 'refused') return new Response('{}', { status: 403 });
        if (this.mode === 'lost_before_write') throw new Error('simulated missing response');
        const payload = JSON.parse(body);
        assert.deepEqual(Object.keys(payload), ['paragraph']);
        this.edit(payload.paragraph.rich_text[0].text.content);
        if (this.mode === 'lost_after_write') throw new Error('simulated missing response');
      }
      assert.ok(['GET', 'PATCH'].includes(method));
      return Response.json({ object: 'block', id: blockId, type: 'paragraph', has_children: false,
        parent: { type: 'page_id', page_id: this.parent },
        last_edited_time: new Date(edit * 1000).toISOString(),
        paragraph: { rich_text: [{ type: 'text', text: { content: text, link: null } }] } });
    },
  };
}

async function fixture(t, options = {}) {
  const directory = await mkdtemp(path.join(tmpdir(), 'miru-notion-weekly-'));
  const phoneToken = randomBytes(32).toString('hex');
  const mcpToken = randomBytes(32).toString('hex');
  const fake = fakeNotion();
  const notion = { enabled: true, blockId, token: syntheticToken, week, ...options };
  let server, url;
  async function close() {
    if (!server?.listening) return;
    const closed = once(server, 'close');
    server.close();
    server.closeAllConnections();
    await closed;
  }
  async function start() {
    server = await oracleServer({ directory, phoneToken, mcpToken, notion, notionFetch: fake.fetch.bind(fake) });
    server.listen(0, '127.0.0.1');
    await once(server, 'listening');
    url = new URL(`http://127.0.0.1:${server.address().port}`);
  }
  await start();
  t.after(async () => {
    await close();
    await unlink(path.join(directory, 'state.json')).catch(error => { if (error.code !== 'ENOENT') throw error; });
    await rmdir(directory);
  });
  return {
    fake,
    restart: async () => { await close(); await start(); },
    async phone(method = 'GET', body, token = 'phone', route = weeklyNotionPath) {
      const headers = { 'content-type': 'application/json' };
      if (token) headers.authorization = 'Bearer ' + (token === 'mcp' ? mcpToken : phoneToken);
      const response = await fetch(new URL(route, url), { method, headers, body: JSON.stringify(body) });
      assert.equal(response.headers.get('cache-control'), 'no-store');
      return { status: response.status, body: await response.json() };
    },
  };
}

const summary = (baseVersion, fields = { routines: { completed: 2, possible: 3 }, review: 'restart_one' }) =>
  ({ week, confirmed: true, baseVersion, summary: fields });

test('requires phone auth, explicit approval, and only selected summary fields for the pinned week', async t => {
  const { fake, phone } = await fixture(t);
  assert.equal((await phone('GET', undefined, null)).status, 401);
  assert.equal((await phone('GET', undefined, 'mcp')).status, 401);
  assert.equal((await phone('POST', {})).status, 405);
  const { body: baseline } = await phone();
  for (const invalid of [
    { ...summary(baseline.version), confirmed: false },
    { ...summary(baseline.version), week: '2026-12-07' },
    { ...summary(baseline.version), destination: blockId },
    summary(baseline.version, { review: 'free text' }),
    summary(baseline.version, { routines: { completed: 3, possible: 2 } }),
    summary(baseline.version, { focus: { goalMinutes: 100, completedMinutes: 20, title: 'private' } }),
    summary(baseline.version, {}),
  ]) assert.equal((await phone('PUT', invalid)).status, 422);
  assert.deepEqual(fake.calls, ['GET']);
  const request = summary(baseline.version);
  const both = await Promise.all([phone('PUT', request), phone('PUT', request)]);
  assert.deepEqual(both.map(result => result.body.state), ['published', 'published']);
  assert.deepEqual(fake.calls.filter(method => method === 'PATCH'), ['PATCH']);
  assert.equal(fake.text(), `미루 주간 요약 · ${week}\n2026-11-30 ~ 2026-12-06\n루틴 완료율 · 2/3회 (66%)\n루틴 회고 · 놓친 날 뒤에는 가능한 루틴 한 가지부터 다시 시작해 보세요.`);
  assert.equal((await phone('PUT', summary(baseline.version, { review: 'all_done' }))).body.error,
    'notion_revision_changed');
  const updated = await phone('PUT', summary(both[0].body.version, { focus: { goalMinutes: 100, completedMinutes: 30 } }));
  assert.equal(updated.body.state, 'published');
  assert.match(fake.text(), /주간 집중 목표 · 100분 중 30분/);
  assert.ok(!fake.text().includes('루틴'));
});

test('reconciles an unknown write after restart using GET and never resends it', async t => {
  const { fake, phone, restart } = await fixture(t);
  const { body: baseline } = await phone();
  fake.mode = 'lost_after_write';
  const pending = await phone('PUT', summary(baseline.version));
  assert.equal(pending.status, 202);
  await restart();
  const lookup = await phone();
  assert.equal(lookup.body.state, 'published');
  assert.equal(lookup.body.contentHash, pending.body.contentHash);
  assert.equal((await phone('PUT', summary(baseline.version))).body.state, 'published');
  assert.deepEqual(fake.calls.filter(method => method === 'PATCH'), ['PATCH']);
});

test('holds an unconfirmed write and disconnect rejects publishing after restart', async t => {
  const { fake, phone, restart } = await fixture(t);
  const { body: baseline } = await phone();
  fake.mode = 'lost_before_write';
  assert.equal((await phone('PUT', summary(baseline.version))).status, 202);
  assert.equal((await phone()).status, 202);
  assert.equal((await phone('PUT', summary(baseline.version))).status, 202);
  assert.deepEqual(fake.calls.filter(method => method === 'PATCH'), ['PATCH']);
  assert.equal((await phone('DELETE')).body.state, 'disconnected');
  await restart();
  const before = fake.calls.length;
  assert.equal((await phone()).body.error, 'notion_disconnected');
  assert.equal((await phone('PUT', summary(baseline.version))).status, 403);
  assert.equal(fake.calls.length, before);
  assert.equal((await phone('GET', undefined, 'phone', '/phone/inbox')).body.revision, 0);
});

test('disabled config and a wrong remote parent allow zero writes', async t => {
  const disabled = await fixture(t, { token: undefined });
  assert.equal((await disabled.phone()).body.error, 'notion_disabled');
  assert.deepEqual(disabled.fake.calls, []);
  const { fake, phone } = await fixture(t);
  const { body: baseline } = await phone();
  fake.parent = blockId;
  assert.equal((await phone('PUT', summary(baseline.version))).body.error, 'notion_target_changed');
  assert.deepEqual(fake.calls, ['GET', 'GET']);
});
