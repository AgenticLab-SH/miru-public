import { McpServer } from '@modelcontextprotocol/sdk/server/mcp.js';
import { date, daySchedule, preview, proposalInput } from './schedule.mjs';

export const scheduleServerInfo = { name: 'miru-schedule', version: '0.2.0' };

export function scheduleTools(read, enqueue) {
  const server = new McpServer(scheduleServerInfo);
  const readOnly = { readOnlyHint: true, openWorldHint: false };
  function result(value, isError = false) {
    return { isError, content: [{ type: 'text', text: JSON.stringify(value) }] };
  }
  function usingSnapshot(callback) {
    return async input => {
      try {
        const data = await read();
        return result({ zone: data.zone, exportedAt: data.exportedAt, ...await callback(data, input) });
      } catch {
        return result({ error: 'snapshot_unavailable' }, true);
      }
    };
  }
  server.registerTool('miru_list_schedules', {
    title: '미루 일정 조회', description: 'Read a day from the last phone sync. The dates use Asia/Seoul.',
    inputSchema: { date }, annotations: readOnly,
  }, usingSnapshot((data, input) => ({ schedules: daySchedule(data, input.date) })));
  server.registerTool('miru_preview_schedule', {
    title: '미루 일정 변경 미리보기', description: 'Preview one new or moved event against the last phone sync.',
    inputSchema: proposalInput, annotations: readOnly,
  }, usingSnapshot(preview));
  if (enqueue) {
    server.registerTool('miru_send_schedule_proposal', {
      title: '미루에 일정 제안 보내기',
      description: 'Send one explicitly requested schedule proposal to the owner’s Miru inbox. Changes require review and confirmation on the phone.',
      inputSchema: proposalInput,
      annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: true, openWorldHint: false },
    }, usingSnapshot(enqueue));
  }
  return server;
}
