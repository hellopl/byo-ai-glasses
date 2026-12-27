// Reminders: "remind me in 20 minutes to take the pizza out". Claude sets them with the tools below (a small MCP
// server on this computer only); when the time comes the phrase is spoken in the glasses, and if they are not worn
// it goes to the phone as a notification. GLASSES_REMINDERS=1 turns them on.
import http from 'node:http';
import { randomBytes, randomUUID } from 'node:crypto';
import { existsSync, readFileSync, renameSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { DIR, HA_BASE, HA_KEY, HA_ON, TZ, on } from './config.mjs';

export const REMINDERS_ON = on(process.env.GLASSES_REMINDERS);
// Home Assistant action for the notification, e.g. notify.mobile_app_pixel or your own script. Gets title and message.
const PUSH = process.env.GLASSES_PUSH_ACTION || '';
const MAX = 50, YEAR = 366 * 86_400_000;
const LATE_MS = 5 * 60_000; // the computer was off at the time: say so
const TALK_MS = 2 * 60_000; // wait this long for a conversation to end

let file = path.join(DIR, 'workdir', 'reminders.json');
let log = console.log, words, speak, isTalking, push = toPhone, items = [], timer = null;

const save = () => { writeFileSync(file + '.new', JSON.stringify(items, null, 1)); renameSync(file + '.new', file); };
const clock = (t) => new Date(t).toLocaleString('sv-SE', { timeZone: TZ }).slice(0, 16);

/** "2026-12-27T18:30" in the user's time zone → a moment. */
export function local(at, zone = TZ) {
  const m = /^(\d{4}-\d{2}-\d{2})[T ](\d{2}:\d{2})(?::\d{2})?$/.exec(String(at).trim());
  if (!m) return NaN;
  const wanted = Date.parse(`${m[1]}T${m[2]}:00Z`);
  const shown = (t) => Date.parse(new Date(t).toLocaleString('sv-SE', { timeZone: zone }).replace(' ', 'T') + 'Z');
  let t = wanted - (shown(wanted) - wanted);
  t -= shown(t) - wanted; // once more for the hours around a clock change
  return t;
}

async function toPhone(text) {
  if (!HA_ON || !/^\w+\.\w+$/.test(PUSH)) return false;
  const r = await fetch(`${HA_BASE}/api/services/${PUSH.replace('.', '/')}`, {
    method: 'POST', signal: AbortSignal.timeout(15_000),
    headers: { authorization: `Bearer ${HA_KEY}`, 'content-type': 'application/json' },
    body: JSON.stringify({ title: words.title, message: text }),
  });
  if (!r.ok) throw new Error(`${PUSH} HTTP ${r.status}`);
  return true;
}

async function deliver(r) {
  const text = Date.now() - r.at > LATE_MS ? words.late(r.text) : words.phrase(r.text);
  const until = Date.now() + TALK_MS;
  while (isTalking() && Date.now() < until) await sleep(2000);
  const spoken = await speak(`reminder-${r.id}-${randomUUID().slice(0, 8)}`, text);
  let pushed = false;
  // Not heard for certain: the notification is worth more than a lost reminder.
  for (let i = 0; !spoken && !pushed && i < 5; i++) {
    try { pushed = await push(r.text); if (!pushed) break; } catch (e) { log('reminder push:', e.message); await sleep(30_000); }
  }
  log(`reminder ${r.id}: ${spoken ? 'spoken in the glasses' : pushed ? 'sent to the phone' : 'NOT DELIVERED'}`);
}

function arm() {
  clearTimeout(timer);
  if (!items.length) return;
  const next = Math.min(...items.map((r) => r.at));
  // A long wait goes in steps: timers are limited to 24 days and drift while a computer sleeps.
  timer = setTimeout(() => {
    const due = items.filter((r) => r.at <= Date.now()).sort((a, b) => a.at - b.at);
    if (due.length) {
      items = items.filter((r) => !due.includes(r));
      save();
      due.reduce((p, r) => p.then(() => deliver(r)).catch((e) => log('reminder:', e.message)), Promise.resolve());
    }
    arm();
  }, Math.max(0, Math.min(next - Date.now(), 60_000)));
}

export function add({ text, in_minutes, at }) {
  text = String(text ?? '').replace(/\s+/g, ' ').trim().slice(0, 300);
  if (!text) throw new Error('text is empty');
  if ((in_minutes == null) === (at == null)) throw new Error('give either in_minutes or at');
  const t = at == null ? Date.now() + Number(in_minutes) * 60_000 : local(at);
  if (!Number.isFinite(t)) throw new Error('at must look like 2026-12-27T18:30 (local time)');
  if (t <= Date.now()) throw new Error(`that time has passed, now it is ${clock(Date.now())}`);
  if (t > Date.now() + YEAR) throw new Error('more than a year ahead');
  if (items.length >= MAX) throw new Error(`there are already ${MAX} reminders`);
  const r = { id: Math.max(0, ...items.map((x) => x.id)) + 1, at: Math.round(t), text };
  items.push(r); save(); arm();
  log(`reminder ${r.id} set for ${clock(r.at)}`);
  return r;
}
export const all = () => [...items].sort((a, b) => a.at - b.at);
export function cancel(id) {
  const r = items.find((x) => x.id === Number(id));
  if (!r) throw new Error(`no reminder ${id}`);
  items = items.filter((x) => x !== r); save(); arm();
  return r;
}

const shown = (r) => `#${r.id} ${clock(r.at)}: ${r.text}`;
const TOOLS = [
  { name: 'set', description: 'Set a one-time reminder. It will be spoken in the user\'s glasses, or sent to their phone if the glasses are off.',
    inputSchema: { type: 'object', required: ['text'], properties: {
      text: { type: 'string', description: 'What to remind of, in the user\'s language, as it should be heard: "take the pizza out"' },
      in_minutes: { type: 'number', exclusiveMinimum: 0, description: 'Minutes from now. Use this or at, not both' },
      at: { type: 'string', description: 'Local date and time, 2026-12-27T18:30' } } },
    run: (a) => `Set ${shown(add(a))}. Now it is ${clock(Date.now())}.` },
  { name: 'list', description: 'All reminders that are still to come.', inputSchema: { type: 'object', properties: {} },
    run: () => all().map(shown).join('\n') || 'No reminders.' },
  { name: 'cancel', description: 'Cancel a reminder by its number from the list.',
    inputSchema: { type: 'object', required: ['id'], properties: { id: { type: 'number' } } },
    run: (a) => `Cancelled ${shown(cancel(a.id))}.` },
];
export const TOOL_NAMES = TOOLS.map((t) => `mcp__reminders__${t.name}`);

export function answer(m) {
  if (m.method === 'initialize') {
    return { protocolVersion: m.params?.protocolVersion || '2025-06-18', capabilities: { tools: {} }, serverInfo: { name: 'reminders', version: '1' } };
  }
  if (m.method === 'ping') return {};
  if (m.method === 'tools/list') return { tools: TOOLS.map(({ run, ...t }) => t) };
  if (m.method === 'tools/call') {
    const tool = TOOLS.find((t) => t.name === m.params?.name);
    try {
      if (!tool) throw new Error('no such tool');
      return { content: [{ type: 'text', text: tool.run(m.params.arguments || {}) }] };
    } catch (e) { return { isError: true, content: [{ type: 'text', text: e.message }] }; }
  }
  return null;
}

/** Opens the tools for Claude (this computer only, a new key every start) and picks up the saved reminders. */
export async function startReminders(o) {
  if (!REMINDERS_ON && !o.test) return;
  ({ log, words, speak, isTalking } = o);
  if (o.push) push = o.push;
  if (o.file) file = o.file;
  if (existsSync(file)) {
    try { items = JSON.parse(readFileSync(file, 'utf8')); } catch (e) { log('reminders.json is broken:', e.message); }
  }
  const key = randomBytes(24).toString('hex');
  const server = http.createServer((req, res) => {
    if (req.headers.authorization !== `Bearer ${key}`) { res.writeHead(401).end(); return; }
    if (req.method !== 'POST') { res.writeHead(405).end(); return; }
    let body = '';
    req.on('data', (d) => { body += d; if (body.length > 1e5) req.destroy(); });
    req.on('end', () => {
      let m; try { m = JSON.parse(body); } catch { res.writeHead(400).end(); return; }
      if (m.id === undefined) { res.writeHead(202).end(); return; }
      const result = answer(m);
      res.writeHead(200, { 'content-type': 'application/json' });
      res.end(JSON.stringify({ jsonrpc: '2.0', id: m.id, ...(result ? { result } : { error: { code: -32601, message: 'unknown method' } }) }));
    });
  });
  await new Promise((resolve, reject) => server.listen(0, '127.0.0.1', resolve).on('error', reject));
  process.env.GLASSES_REMINDERS_URL = `http://127.0.0.1:${server.address().port}/`;
  process.env.GLASSES_REMINDERS_KEY = key;
  log(`reminders: ${items.length} to come`);
  arm();
}
