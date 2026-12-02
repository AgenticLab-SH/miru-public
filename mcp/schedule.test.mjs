import assert from 'node:assert/strict';
import { mkdtemp, rm, rmdir, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { test } from 'node:test';
import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { StdioClientTransport } from '@modelcontextprotocol/sdk/client/stdio.js';

test('MCP lists an overnight schedule, protects fixed events and previews without writing', async () => {
  const temp = await mkdtemp(path.join(os.tmpdir(), 'miru-mcp-test-'));
  const file = path.join(temp, 'schedule.json');
  const payload = JSON.stringify({ version: 1, zone: 'Asia/Seoul', exportedAt: '2026-12-02T01:00:00Z', schedules: [
    { id: 'fixed', title: '야간 근무', start: '2026-12-02T23:50', end: '2026-12-03T00:30', fixed: true },
    { id: 'move', title: '읽기', start: '2026-12-03T09:00', end: '2026-12-03T09:30', fixed: false },
  ] });
  const client = new Client({ name: 'fixture', version: '1' });
  const transport = new StdioClientTransport({ command: process.execPath,
    args: [fileURLToPath(new URL('server.mjs', import.meta.url))], env: { MIRU_SCHEDULE_SNAPSHOT: file } });
  try {
    await writeFile(file, payload);
    await client.connect(transport);
    assert.deepEqual((await client.listTools()).tools.map(tool => tool.name).sort(),
      ['miru_list_schedules', 'miru_preview_schedule']);
    const call = async (name, args) => JSON.parse((await client.callTool({ name, arguments: args })).content[0].text);
    const day = await call('miru_list_schedules', { date: '2026-12-03' });
    assert.deepEqual(day.schedules.map(event => event.id), ['fixed', 'move']);
    const start = { date: '2026-12-03', start: '00:29', end: '00:50' };
    assert.equal((await call('miru_preview_schedule', { ...start, id: 'fixed' })).reason, 'fixed_schedule');
    assert.equal((await call('miru_preview_schedule', { ...start, id: 'move' })).reason, 'overlap');
    const plan = await call('miru_preview_schedule', { ...start, id: 'move', start: '00:30' });
    assert.equal(plan.allowed, true);
    assert.deepEqual(plan.phoneProposal, { ...start, start: '00:30' });
    assert.deepEqual(await call('miru_list_schedules', { date: '2026-12-03' }), day);
    await writeFile(file, '{bad json');
    assert.equal((await call('miru_list_schedules', { date: '2026-12-03' })).error, 'snapshot_unavailable');
  } finally {
    await client.close();
    await rm(file, { force: true });
    await rmdir(temp);
  }
});
