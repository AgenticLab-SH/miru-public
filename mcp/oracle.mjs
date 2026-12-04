import { createHash, randomUUID, timingSafeEqual, webcrypto } from 'node:crypto';
import { mkdir, readFile, realpath, rename, unlink, writeFile } from 'node:fs/promises';
import { createServer } from 'node:http';
import path from 'node:path';
import { pathToFileURL } from 'node:url';
import { WebStandardStreamableHTTPServerTransport } from '@modelcontextprotocol/sdk/server/webStandardStreamableHttp.js';
import { z } from 'zod';
import { preview, scheduleSnapshot } from './schedule.mjs';
import { scheduleServerInfo, scheduleTools } from './tools.mjs';
import { notionWeeklyRoute, NotionWeeklyError, weeklyNotionPath } from './notion-weekly.mjs';

// Node 18 exposes Web Crypto as a module but does not enable the global used by the MCP transport.
globalThis.crypto ??= webcrypto;

const maxBody = 512_000;
const inboxLimit = 100;
const dayMs = 86_400_000;
const modernVersion = '2026-07-28';
const legacyVersion = '2025-11-25';
class RequestError extends Error {
  constructor(status, message) { super(message); this.status = status; }
}

async function jsonBody(req, limit = maxBody) {
  if (req.headers['content-type']?.split(';')[0].trim() !== 'application/json')
    throw new RequestError(415, 'json_required');
  const chunks = [];
  let bytes = 0;
  // Keep the stream available for a bounded error response on overflow.
  for await (const chunk of req.iterator({ destroyOnReturn: false })) {
    bytes += chunk.length;
    if (bytes > limit) {
      req.resume();
      throw new RequestError(413, 'body_too_large');
    }
    chunks.push(chunk);
  }
  try { return JSON.parse(new TextDecoder('utf-8', { fatal: true }).decode(Buffer.concat(chunks))); }
  catch { throw new RequestError(400, 'invalid_json'); }
}

const hash = value => createHash('sha256').update(value).digest();
const ackSchema = z.object({ id: z.string().regex(/^[a-f0-9]{64}$/),
  decision: z.enum(['applied', 'dismissed']) }).strict();
const publishSchema = z.object({
  baseRevision: z.number().int().nonnegative().safe(),
  snapshot: scheduleSnapshot,
}).strict();

const phoneRoutes = new Set(['/phone/inbox', '/phone/publish', '/phone/ack', weeklyNotionPath]);

export async function oracleServer({ directory, phoneToken, mcpToken, phonePort, notion, notionFetch }) {
  if (!path.isAbsolute(directory) || !/^[a-f0-9]{64}$/.test(phoneToken ?? '') ||
      !/^[a-f0-9]{64}$/.test(mcpToken ?? '') || phoneToken === mcpToken)
    throw new Error('Miru requires an absolute state directory and separate high-entropy credentials');
  await mkdir(directory, { recursive: true, mode: 0o700 });
  const file = path.join(directory, 'state.json');
  let state;
  try { state = JSON.parse(await readFile(file, 'utf8')); }
  catch (error) {
    if (error.code !== 'ENOENT') throw error;
    state = { revision: 0, snapshot: null, inbox: [] };
  }
  if (!Number.isSafeInteger(state.revision) || state.revision < 0 || !Array.isArray(state.inbox))
    throw new Error('Invalid Miru state');
  if (state.snapshot) scheduleSnapshot.parse(state.snapshot);
  let pending = Promise.resolve();
  const phoneDigest = hash(`Bearer ${phoneToken}`);
  const mcpDigest = hash(`Bearer ${mcpToken}`);
  function authorize(req, digest) {
    if (!timingSafeEqual(hash(req.headers.authorization ?? ''), digest))
      throw new RequestError(401, 'unauthorized');
  }
  function update(action) {
    async function commit() {
      const { next, result } = action(state);
      if (next !== state) {
        const temp = `${file}.${randomUUID()}.tmp`;
        try {
          await writeFile(temp, JSON.stringify(next), { flag: 'wx', mode: 0o600 });
          await rename(temp, file);
        } finally { await unlink(temp).catch(() => {}); }
        state = next;
      }
      return result;
    }
    const write = pending.then(commit);
    pending = write.catch(() => {});
    return write;
  }
  const notionRoute = notionWeeklyRoute({ config: notion, fetcher: notionFetch, checkpoint: next =>
    next === undefined ? Promise.resolve(state.notionWeekly ?? {}) : update(data => ({
      next: { ...data, notionWeekly: next },
    })) });
  const active = item => item.decision === 'pending' && Date.parse(item.createdAt) + 7 * dayMs > Date.now();
  const inventory = data => ({ revision: data.revision, proposals: data.inbox.filter(active) });
  async function enqueue(_snapshot, input) {
    return update(data => {
      const draft = preview(data.snapshot, input);
      if (!draft.allowed) return { next: data, result: draft };
      const id = hash(JSON.stringify([input.id ?? null, draft.before, draft.after])).toString('hex');
      const existing = data.inbox.find(item => item.id === id);
      if (existing) return { next: data, result: { id, decision: active(existing) ? 'pending'
        : existing.decision === 'pending' ? 'expired' : existing.decision } };
      const inbox = data.inbox.filter(item => Date.parse(item.createdAt) + 30 * dayMs > Date.now());
      if (inbox.length >= inboxLimit) return { next: data, result: { allowed: false, reason: 'inbox_full' } };
      const proposal = { id, before: draft.before, after: draft.after,
        phoneProposal: draft.phoneProposal, createdAt: new Date().toISOString(), decision: 'pending' };
      return { next: { ...data, inbox: [...inbox, proposal] },
        result: { id, decision: 'pending', instruction: 'Open Miru → 오늘 → 일정 도구 → Oracle 일정 연결 to review.' } };
    });
  }
  function send(res, status, body) {
    res.writeHead(status, { 'content-type': 'application/json; charset=utf-8' });
    res.end(JSON.stringify(body));
  }
  const limits = { requestTimeout: 15_000, headersTimeout: 10_000 };
  const handle = async (req, res) => {
    res.setHeader('cache-control', 'no-store');
    try {
      if (req.url === '/healthz' && req.method === 'GET') return send(res, 200, { ready: true });
      if (req.url === '/mcp') {
        authorize(req, mcpDigest);
        if (req.method === 'GET' || req.method === 'DELETE') return send(res, 405, { error: 'stateless_transport' });
        if (req.method !== 'POST') return send(res, 405, { error: 'method_not_allowed' });
        const body = await jsonBody(req);
        if (body?.jsonrpc === '2.0' && body.method === 'server/discover' &&
            (typeof body.id === 'string' || typeof body.id === 'number')) {
          return send(res, 200, { jsonrpc: '2.0', id: body.id, result: {
            resultType: 'complete', supportedVersions: [modernVersion, legacyVersion], capabilities: { tools: {} },
            _meta: { 'io.modelcontextprotocol/serverInfo': scheduleServerInfo },
          } });
        }
        const modern = req.headers['mcp-protocol-version'] === modernVersion ||
          body?.params?._meta?.['io.modelcontextprotocol/protocolVersion'] === modernVersion;
        const headers = new Headers({ 'content-type': 'application/json',
          accept: 'application/json, text/event-stream', 'mcp-protocol-version': modern ? legacyVersion
            : req.headers['mcp-protocol-version'] ?? legacyVersion });
        const transport = new WebStandardStreamableHTTPServerTransport({ sessionIdGenerator: undefined, enableJsonResponse: true });
        const mcp = scheduleTools(async () => {
          if (!state.snapshot) throw new Error('Phone has not synced');
          return state.snapshot;
        }, enqueue);
        await mcp.connect(transport);
        try {
          const response = await transport.handleRequest(new Request('http://127.0.0.1/mcp', {
            method: 'POST', headers, body: JSON.stringify(body),
          }), { parsedBody: body });
          if (!response.body) { res.writeHead(response.status); return res.end(); }
          const reply = await response.json();
          if (modern && reply.result) reply.result = { resultType: 'complete', ...reply.result };
          return send(res, response.status, reply);
        } finally {
          await mcp.close();
        }
      }
      if (!phoneRoutes.has(req.url))
        return send(res, 404, { error: 'not_found' });
      authorize(req, phoneDigest);
      if (req.url === weeklyNotionPath) {
        const result = await notionRoute(req.method, () => jsonBody(req, 4096));
        return send(res, result.state === 'unknown' ? 202 : 200, result);
      }
      if (req.url === '/phone/inbox' && req.method === 'GET') return send(res, 200, inventory(state));
      if (req.url === '/phone/publish' && req.method === 'PUT') {
        const parsed = publishSchema.safeParse(await jsonBody(req));
        if (!parsed.success) throw new RequestError(422, 'invalid_snapshot');
        const { baseRevision, snapshot } = parsed.data;
        return send(res, 200, await update(data => {
          const same = JSON.stringify(data.snapshot?.schedules) === JSON.stringify(snapshot.schedules);
          if (same) return { next: data, result: inventory(data) };
          if (baseRevision !== data.revision) throw new RequestError(409, 'revision_changed');
          const next = { ...data, revision: data.revision + 1, snapshot: { ...snapshot, exportedAt: new Date().toISOString() } };
          return { next, result: inventory(next) };
        }));
      }
      if (req.url === '/phone/ack' && req.method === 'POST') {
        const parsed = ackSchema.safeParse(await jsonBody(req));
        if (!parsed.success) throw new RequestError(422, 'invalid_decision');
        const { id, decision } = parsed.data;
        return send(res, 200, await update(data => {
          const prior = data.inbox.find(item => item.id === id);
          if (!prior) throw new RequestError(404, 'proposal_not_found');
          if (prior.decision === decision) return { next: data, result: inventory(data) };
          if (!active(prior)) throw new RequestError(409, 'proposal_closed');
          const next = { ...data, inbox: data.inbox.map(item => item.id === id ? { ...item, decision } : item) };
          return { next, result: inventory(next) };
        }));
      }
      send(res, 405, { error: 'method_not_allowed' });
    } catch (error) {
      if (res.headersSent) res.destroy();
      else {
        const known = error instanceof RequestError || error instanceof NotionWeeklyError;
        send(res, known ? error.status : 500, { error: known ? error.message : 'operation_failed' });
      }
    }
  };
  const server = createServer(limits, handle);
  if (phonePort != null) {
    const phoneServer = createServer(limits, (req, res) => {
      if (phoneRoutes.has(req.url)) return void handle(req, res);
      res.setHeader('cache-control', 'no-store');
      send(res, 404, { error: 'not_found' });
    });
    phoneServer.listen(phonePort, '127.0.0.1');
    server.on('close', () => phoneServer.close());
  }
  return server;
}

if (process.argv[1] && import.meta.url === pathToFileURL(await realpath(process.argv[1])).href) {
  const server = await oracleServer({ directory: process.env.MIRU_STATE_DIR,
    phoneToken: process.env.MIRU_PHONE_TOKEN, mcpToken: process.env.MIRU_MCP_TOKEN,
    phonePort: 18796, notion: { enabled: process.env.MIRU_NOTION_ENABLED === '1',
      token: process.env.MIRU_NOTION_TOKEN, blockId: process.env.MIRU_NOTION_WEEKLY_BLOCK_ID,
      week: process.env.MIRU_NOTION_WEEK } });
  server.listen(Number(process.env.MIRU_PORT ?? 18794), '127.0.0.1');
}
