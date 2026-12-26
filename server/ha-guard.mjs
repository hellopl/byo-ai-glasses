#!/usr/bin/env node
// PreToolUse hook for Claude in the glasses: Home Assistant actions on protected equipment
// (heating, relays, locks, network, PC…) pass only if the user's current message is a confirmation
// ("yes", "да"…). The server writes it to workdir/turn.json before every question.
import { readFileSync, appendFileSync } from 'node:fs';
import { join } from 'node:path';

const SAFE_DOMAINS = new Set(['light', 'media_player', 'vacuum', 'humidifier']);
// Add your own names to GLASSES_PROTECTED, comma-separated: "pump, water heater, away mode".
const EXTRA = (process.env.GLASSES_PROTECTED || '').split(',').map((s) => s.trim().toLowerCase().replace(/ё/g, 'е'))
  .filter(Boolean).map((s) => s.replace(/[.*+?^$\{\}()|[\]\\]/g, '\\$&'));
const PROTECTED_RE = new RegExp(['кот[её]л', 'отоплен', 'рекуператор', 'вентиляц', 'реле', 'т[её]плый пол', 'замок', 'ворота',
  'сигнализац', '(^|\\s)пк(\\s|$)', 'компьютер', 'отпуск', 'boiler', 'heat', 'ventilation', 'relay', 'lock', 'gate', 'garage',
  'alarm', 'computer', 'adguard', 'zigbee', 'router', ...EXTRA].join('|'), 'i');
const CONFIRM_TTL_MS = 3 * 60_000;

const input = JSON.parse(readFileSync(0, 'utf8'));
const tool = String(input.tool_name || '').split('__').pop();
const args = input.tool_input || {};
const cwd = input.cwd || process.cwd();
const norm = (s) => String(s ?? '').toLowerCase().replace(/ё/g, 'е').trim();
const list = (v) => (Array.isArray(v) ? v : v == null ? [] : [v]).map(norm);
// Switches that are harmless to toggle without a "yes", comma-separated: "christmas tree, garland".
// Protected words above still win.
const SAFE_NAMES = (process.env.GLASSES_SAFE || '').split(',').map(norm).filter(Boolean);

function log(msg) {
  try { appendFileSync(join(cwd, 'ha-guard.log'), `${new Date().toISOString()} ${msg}\n`); } catch {}
}

// Names and domains of the entities exposed to Assist (from GetLiveContext).
async function liveEntities() {
  const r = await fetch(process.env.GLASSES_HA_MCP_URL, {
    method: 'POST',
    headers: {
      authorization: `Bearer ${process.env.GLASSES_HA_KEY}`,
      'content-type': 'application/json',
      accept: 'application/json, text/event-stream',
    },
    body: JSON.stringify({ jsonrpc: '2.0', id: 1, method: 'tools/call',
      params: { name: process.env.GLASSES_HA_CONTEXT_TOOL || 'GetLiveContext', arguments: {} } }),
    signal: AbortSignal.timeout(5000),
  });
  const yaml = JSON.parse((await r.json()).result.content[0].text).result;
  const out = [];
  for (const block of yaml.split(/\n- names: /).slice(1)) {
    const name = block.split('\n')[0];
    const domain = (block.match(/\n {2}domain: (\S+)/) || [])[1];
    out.push({ name: norm(name), domain });
  }
  return out;
}

async function isProtected() {
  if (tool === 'HassClimateSetTemperature') return 'heating temperature';
  if (tool !== 'HassTurnOn' && tool !== 'HassTurnOff') return null;
  const name = norm(args.name);
  const domains = list(args.domain);
  const safeDomainsOnly = domains.length > 0 && domains.every((d) => SAFE_DOMAINS.has(d));
  if (!name) return safeDomainsOnly ? null : 'a group action on more than lights and media';
  if (PROTECTED_RE.test(name)) return name;
  if (SAFE_NAMES.some((s) => name.includes(s))) return null;
  let found = [];
  try {
    found = (await liveEntities()).filter((e) => e.name === name || e.name.split(', ').includes(name));
  } catch (e) {
    log(`live context error: ${e.message}`);
  }
  // A lamp on a relay switch ("… (лампа)", "lamp") counts as a light, not as equipment.
  const safe = (e) => SAFE_DOMAINS.has(e.domain) || (e.domain === 'switch' && /ламп|свет|lamp|light/.test(e.name));
  if (found.length) return found.every(safe) ? null : `${name} (${found.map((e) => e.domain).join(',')})`;
  return safeDomainsOnly ? null : `${name} (not found among the devices)`;
}

function confirmed() {
  try {
    const t = JSON.parse(readFileSync(join(cwd, 'turn.json'), 'utf8'));
    return t.confirmed === true && Date.now() - t.at < CONFIRM_TTL_MS;
  } catch {
    return false;
  }
}

const what = await isProtected();
if (!what) process.exit(0);
if (confirmed()) {
  log(`ALLOW (confirmed) ${tool} ${JSON.stringify(args)}`);
  process.exit(0);
}
log(`DENY ${tool} ${JSON.stringify(args)}: ${what}`);
process.stdout.write(JSON.stringify({
  hookSpecificOutput: {
    hookEventName: 'PreToolUse',
    permissionDecision: 'deny',
    permissionDecisionReason: `Protected equipment (${what}). Nothing was done. Briefly ask the user, in their language, whether to go ahead, `
      + 'and do it only if they answer "yes".',
  },
}));
