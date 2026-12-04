import { randomBytes } from 'node:crypto';
import { mkdtemp, rm } from 'node:fs/promises';
import { once } from 'node:events';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { StreamableHTTPClientTransport } from '@modelcontextprotocol/sdk/client/streamableHttp.js';
import { oracleServer } from './oracle.mjs';

test('phone → MCP → proposal → phone survives a restart and rejects conflicting writers', async t => {
  const directory = await mkdtemp(path.join(tmpdir(), 'miru-oracle-'));
  const phoneToken = randomBytes(32).toString('hex');
  const mcpToken = randomBytes(32).toString('hex');
  let server, url;
  async function start() {
    server = await oracleServer({ directory, phoneToken, mcpToken });
    server.listen(0, '127.0.0.1');
    await once(server, 'listening');
    url = new URL(`http://127.0.0.1:${server.address().port}`);
  }
  function stop() {
    return new Promise((resolve, reject) => server.close(error => error ? reject(error) : resolve()));
  }
  await start();
  t.after(async () => { await stop(); await rm(directory, { recursive: true, force: true }); });
  const phone = (route, method = 'GET', body, key = phoneToken) => fetch(new URL(route, url), {
    method, headers: { authorization: `Bearer ${key}`, 'content-type': 'application/json' }, body: JSON.stringify(body),
  });
  assert.equal((await phone('/phone/inbox', 'GET', undefined, mcpToken)).status, 401);
  assert.equal((await phone('/mcp', 'POST')).status, 401);
  const modern = (method, params = {}) => fetch(new URL('/mcp', url), { method: 'POST',
    headers: { authorization: `Bearer ${mcpToken}`, 'content-type': 'application/json',
      accept: 'application/json, text/event-stream', 'mcp-protocol-version': '2026-07-28' },
    body: JSON.stringify({ jsonrpc: '2.0', id: method, method, params }) });
  const discovery = await (await modern('server/discover')).json();
  assert.equal(discovery.result._meta['io.modelcontextprotocol/serverInfo'].name, 'miru-schedule');
  assert.equal(discovery.result.supportedVersions[0], '2026-07-28');
  const catalog = await (await modern('tools/list')).json();
  assert.equal(catalog.result.resultType, 'complete');
  assert.equal(catalog.result.tools.length, 3);
  for (const name of ['miru_preview_schedule', 'miru_send_schedule_proposal']) {
    const { inputSchema } = catalog.result.tools.find(tool => tool.name === name);
    assert.deepEqual(inputSchema.properties.start, inputSchema.properties.end);
    assert.equal(inputSchema.properties.end.type, 'string');
    assert.ok(!JSON.stringify(inputSchema).includes('"$ref"'));
    assert.equal(inputSchema.properties.title.maxLength, 80);
  }
  const fixed = { id: 'fixed', title: '고정 일정', start: '2026-12-03T23:50',
    end: '2026-12-04T00:10', fixed: true };
  const snapshot = { version: 1, zone: 'Asia/Seoul', exportedAt: new Date().toISOString(), schedules: [fixed] };
  const publish = (baseRevision, schedules) => phone('/phone/publish', 'PUT',
    { baseRevision, snapshot: { ...snapshot, schedules } });
  assert.equal((await (await publish(0, [fixed])).json()).revision, 1);
  assert.equal((await (await publish(0, [fixed])).json()).revision, 1);
  assert.equal((await publish(0, [])).status, 409);

  const client = new Client({ name: 'miru-local-check', version: '1.0.0' });
  await client.connect(new StreamableHTTPClientTransport(new URL('/mcp', url),
    { requestInit: { headers: { authorization: `Bearer ${mcpToken}` } } }));
  assert.equal((await client.listTools()).tools.length, 3);
  const call = async (name, args) => JSON.parse((await client.callTool({ name, arguments: args })).content[0].text);
  const date = '2026-12-04';
  assert.deepEqual((await call('miru_list_schedules', { date })).schedules, [fixed]);
  assert.equal((await call('miru_preview_schedule', { id: fixed.id, date, start: '09:00', end: '09:20' })).reason, 'fixed_schedule');
  const args = { title: '연결 시험', date, start: '09:00', end: '09:20' };
  assert.equal((await client.callTool({ name: 'miru_send_schedule_proposal',
    arguments: { ...args, title: '연결\u0001시험' } })).isError, true);
  const first = await call('miru_send_schedule_proposal', args);
  assert.equal(first.decision, 'pending');
  assert.equal((await call('miru_send_schedule_proposal', args)).id, first.id);
  assert.equal((await call('miru_list_schedules', { date })).schedules.length, 1);
  await client.close();
  await stop();
  await start();
  const inbox = await (await phone('/phone/inbox')).json();
  assert.equal(inbox.proposals.length, 1);
  assert.equal(inbox.proposals[0].id, first.id);
  const added = { id: 'new', title: args.title, start: `${date}T09:00`, end: `${date}T09:20`, fixed: false };
  assert.equal((await (await publish(1, [fixed, added])).json()).revision, 2);
  const ack = { id: first.id, decision: 'applied' };
  assert.deepEqual((await (await phone('/phone/ack', 'POST', ack)).json()).proposals, []);
  assert.equal((await phone('/phone/ack', 'POST', ack)).status, 200);
});
