import path from 'node:path';
import { StdioServerTransport } from '@modelcontextprotocol/sdk/server/stdio.js';
import { readSnapshot } from './schedule.mjs';
import { scheduleTools } from './tools.mjs';

const file = process.env.MIRU_SCHEDULE_SNAPSHOT;
if (!file || !path.isAbsolute(file)) throw new Error('Set MIRU_SCHEDULE_SNAPSHOT to an owner-selected absolute file path');
await scheduleTools(() => readSnapshot(file)).connect(new StdioServerTransport());
