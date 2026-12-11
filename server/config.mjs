// Settings: server/.env (created by install.sh) → environment variables. Must be imported first.
import { readFileSync, writeFileSync, existsSync } from 'node:fs';
import { randomBytes } from 'node:crypto';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

export const DIR = path.dirname(fileURLToPath(import.meta.url));

/** KEY=VALUE lines; variables already set in the environment win. */
export function loadEnv(file, env = process.env) {
  if (!existsSync(file)) return;
  for (const line of readFileSync(file, 'utf8').split(/\r?\n/)) {
    const m = line.match(/^\s*([A-Z][A-Z0-9_]*)\s*=\s*(.*?)\s*$/);
    if (!m || m[1] in env) continue;
    env[m[1]] = m[2].replace(/^(["'])(.*)\1$/, '$2');
  }
}
loadEnv(process.env.GLASSES_ENV_FILE || path.join(DIR, '.env'));
const env = process.env;

export const on = (v) => /^(1|on|true|yes)$/i.test(v || '');
export const list = (v) => (v || '').split(',').map((s) => s.trim()).filter(Boolean);

export const PORT = Number(env.PORT || 8787);
export const HOST = env.HOST || '127.0.0.1';
export const MODEL = env.CLAUDE_MODEL || 'sonnet';
export const DEEP_MODEL = env.CLAUDE_DEEP_MODEL || 'opus';
export const LANG = env.GLASSES_LANG === 'ru' ? 'ru' : 'en';
export const TZ = env.TZ_NAME || Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC';
export const IDLE_RESET_MS = Number(env.IDLE_RESET_MIN || 10) * 60_000; // longer silence starts a new conversation
/** Where to save photos from the glasses; empty means do not save. */
export const PHOTO_DIR = env.GLASSES_PHOTO_DIR || '';

/** Token from a file; the file is created if missing. */
export function tokenFile(name) {
  const file = path.join(DIR, name);
  if (!existsSync(file)) writeFileSync(file, randomBytes(24).toString('hex') + '\n', { mode: 0o600 });
  const token = readFileSync(file, 'utf8').trim();
  if (token.length < 16) throw new Error(`${file}: token is empty or too short, delete the file to make a new one`);
  return token;
}

// Token access is the default. It can only be turned off explicitly, and only if the server is not on the network.
const authOff = /^(off|0|false|no)$/i.test(env.GLASSES_AUTH || '');
if (authOff && !['127.0.0.1', '::1', 'localhost'].includes(HOST)) {
  throw new Error('GLASSES_AUTH=off is allowed only with HOST=127.0.0.1');
}
export const TOKEN = authOff ? null : tokenFile('.token');

// Home Assistant: the Supervisor inside an add-on, otherwise HA_URL + HA_TOKEN (a long-lived access token).
const supervisor = !!env.SUPERVISOR_TOKEN && !env.HA_URL;
export const HA_BASE = supervisor ? 'http://supervisor/core' : (env.HA_URL || '').replace(/\/+$/, '');
export const HA_KEY = supervisor ? env.SUPERVISOR_TOKEN : env.HA_TOKEN || '';
export const HA_ON = !!HA_BASE && !!HA_KEY && env.GLASSES_HA !== '0';
// Read by mcp.json and ha-guard.mjs (inherited by the claude process).
if (HA_ON) {
  env.GLASSES_HA_MCP_URL = HA_BASE + '/api/mcp';
  env.GLASSES_HA_KEY = HA_KEY;
}
