// BYO AI Glasses: HTTP → a persistent `claude` process (stream-json, on a subscription) → answer.
// No dependencies, Node 20+. Settings: .env (see .env.example), access: by token (.token).
import { SpeechStream } from './speech.mjs';
import { DIR, PORT, HOST, MODEL, DEEP_MODEL, LANG, TZ, IDLE_RESET_MS, PHOTO_DIR, TOKEN, HA_BASE, HA_KEY, HA_ON, on, list, tokenFile } from './config.mjs';
import { speak, toWav, startVoices, stopVoices, TTS_ON, RATE, sileroAlive, grokOn, grokUsage } from './voice.mjs';
import { DEVICE_ON, startDevice, deviceEvents, isTalking } from './home-device.mjs';
import { startSay, waitForPhrase, claim, sayOwn } from './home-say.mjs';
import { REMINDERS_ON, TOOL_NAMES, startReminders } from './reminders.mjs';
import * as diary from './diary.mjs';
import http from 'node:http';
import { once } from 'node:events';
import { spawn } from 'node:child_process';
import { readFileSync, writeFileSync, appendFileSync, existsSync, mkdirSync, copyFileSync } from 'node:fs';
import { createHash, timingSafeEqual } from 'node:crypto';
import path from 'node:path';

const T = await import(`./prompts/${LANG}.mjs`);
const WORKDIR = path.join(DIR, 'workdir');
const TIMEOUT_MS = 90_000;
// The user's profile (Claude edits it on "remember…"). GLASSES_PROFILE can point to a file shared with other assistants.
const PROFILE = process.env.GLASSES_PROFILE || path.join(WORKDIR, 'profile.md');
// How Claude sees it: "./profile.md" inside the work folder, an absolute path outside it
// (permission rules write absolute paths as "//abs/path").
const PROFILE_REL = path.relative(WORKDIR, PROFILE);
const PROFILE_SHOWN = PROFILE_REL.startsWith('..') || path.isAbsolute(PROFILE_REL) ? PROFILE : './' + PROFILE_REL;
const PROFILE_RULE = PROFILE_SHOWN.startsWith('/') ? '/' + PROFILE_SHOWN : PROFILE_SHOWN;
// Bridge for Home Assistant (Claude as an Assist agent): a separate port, only /ask and /tts, its own token.
const HA_BRIDGE_PORT = on(process.env.HA_BRIDGE) ? Number(process.env.HA_BRIDGE_PORT || 8790) : 0;
const HA_TOKEN = HA_BRIDGE_PORT ? tokenFile('.ha-token') : null;
mkdirSync(WORKDIR, { recursive: true });
if (!existsSync(PROFILE)) copyFileSync(path.join(DIR, 'profile.example.md'), PROFILE);

const readIf = (file) => { try { return file ? readFileSync(file, 'utf8').trim() : ''; } catch { return ''; } };
// Optional: personal instructions about the home and a knowledge base (read only).
const HOME_FILE = path.join(DIR, 'local', 'home.md');
const KB_INDEX = process.env.GLASSES_KB_INDEX || '';
const KB_READ = list(process.env.GLASSES_KB_READ).map((p) => `Read(/${p})`); // /abs/path/** → Read(//abs/path/**)
const kbPrompt = () => {
  const index = readIf(KB_INDEX);
  return index ? `\n\n${T.kb}\n\n--- ${KB_INDEX} ---\n${index}` : '';
};

// Home Assistant through its MCP server (claude takes the address and token from the environment, see config.mjs).
// Tool names differ between HA versions by a prefix ("intent__"), so compare the tail.
const HA_ALLOWED = new Set(['GetLiveContext', 'render_template', 'HassTurnOn', 'HassTurnOff', 'HassLightSet',
  'HassClimateSetTemperature', 'HassHumidifierSetpoint', 'HassHumidifierMode', 'HassVacuumStart',
  'HassVacuumReturnToBase', 'HassVacuumCleanArea', 'HassMediaUnpause', 'HassMediaPause', 'HassMediaNext',
  'HassMediaPrevious', 'HassSetVolume', 'HassSetVolumeRelative', 'HassMediaPlayerMute', 'HassMediaPlayerUnmute',
  'get_items', 'HassListAddItem', 'HassListCompleteItem', 'HassListRemoveItem', 'broadcast', 'get_history',
  ...list(process.env.GLASSES_HA_TOOLS)]); // e.g. your own scripts: music_search
const tail = (name) => name.split('__').pop();
let haTools = [];
let haReady = false;
let haDenied = []; // the other HA MCP tools (config, logs, call_action…), kept out of the context
const GUARD = JSON.stringify({ hooks: { PreToolUse: [{ matcher: 'mcp__homeassistant__.*',
  hooks: [{ type: 'command', command: `node ${path.join(DIR, 'ha-guard.mjs')}`, timeout: 10 }] }] } });

async function loadHaTools() {
  if (!HA_ON) return;
  try {
    const r = await fetch(HA_BASE + '/api/mcp', {
      method: 'POST', signal: AbortSignal.timeout(8000),
      headers: { authorization: `Bearer ${HA_KEY}`, 'content-type': 'application/json',
        accept: 'application/json, text/event-stream' },
      body: JSON.stringify({ jsonrpc: '2.0', id: 1, method: 'tools/list', params: {} }),
    });
    const names = (await r.json()).result.tools.map((t) => t.name);
    const full = (t) => `mcp__homeassistant__${t}`;
    haTools = names.filter((t) => HA_ALLOWED.has(tail(t))).map(full);
    haDenied = names.filter((t) => !HA_ALLOWED.has(tail(t))).map(full);
    log(`HA MCP: ${haTools.length} allowed, ${haDenied.length} hidden`);
    // ha-guard.mjs needs the name (it inherits the environment).
    process.env.GLASSES_HA_CONTEXT_TOOL = names.find((t) => tail(t) === 'GetLiveContext') || 'GetLiveContext';
    haReady = true;
  } catch (e) {
    log('HA MCP tools/list failed:', e.message);
    // HA is not up yet: retry and start a new process with the home tools.
    setTimeout(async () => { await loadHaTools(); if (haReady && !pending) reset(); }, 60_000).unref();
  }
}

// Confirmation in the current phrase, for ha-guard.mjs.
const CONFIRM_RE = /(^|[^а-яё])(да|ага|угу|подтверждаю|подтверждено|конечно|давай)([^а-яё]|$)|\b(yes|yeah|confirm|confirmed)\b/i;
// Other languages by the speech language of the app. Stricter, because "tak" or "ja" also start ordinary phrases:
// the word must come first in a short phrase. GLASSES_YES adds words for any language.
const YES = { pl: 'tak|potwierdzam', uk: 'так|підтверджую', de: 'ja|bestätige', fr: 'oui|je confirme', es: 'sí|confirmo',
  it: 'sì|confermo', pt: 'sim|confirmo', nl: 'ja|bevestig', cs: 'ano|potvrzuji', sk: 'áno|potvrdzujem', sv: 'ja', da: 'ja', nb: 'ja' };
const YES_OWN = list(process.env.GLASSES_YES).map((w) => w.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('|');
function confirms(text, lang) {
  if (CONFIRM_RE.test(text)) return true;
  const words = [YES[lang.split('-')[0]], YES_OWN].filter(Boolean).join('|');
  return !!words && text.trim().split(/\s+/).length <= 4 && new RegExp(`^(?:${words})(?![\\p{L}])`, 'iu').test(text.trim());
}
function markTurn(text, lang) {
  try {
    writeFileSync(path.join(WORKDIR, 'turn.json'), JSON.stringify({ confirmed: confirms(text, lang), at: Date.now() }));
  } catch (e) { log('turn.json:', e.message); }
}

const systemPrompt = () => [
  T.system,
  HA_ON && T.home,
  REMINDERS_ON && T.reminders,
  readIf(HOME_FILE),
  `--- ${PROFILE_SHOWN} ---\n` + (readIf(PROFILE) || T.empty),
].filter(Boolean).join('\n\n') + kbPrompt();

const log = (...a) => console.log(new Date().toISOString().slice(11, 19), ...a);

// ---- persistent claude process ----
let proc = null, buf = '', pending = null; // pending = {resolve, reject, timer}
let queue = Promise.resolve();
let lastAt = 0; // time of the last question

const claudeArgs = (model, system) => ['-p', '--input-format', 'stream-json', '--output-format', 'stream-json',
  '--include-partial-messages', '--verbose', '--model', model, '--strict-mcp-config', '--setting-sources', '', '--append-system-prompt', system,
  '--tools', 'WebSearch,WebFetch,Read,Edit' + (KB_READ.length ? ',Grep,Glob' : ''),
  ...(HA_ON || REMINDERS_ON ? ['--mcp-config', ...(HA_ON ? [path.join(DIR, 'mcp.json')] : []),
    ...(REMINDERS_ON ? [path.join(DIR, 'mcp-reminders.json')] : [])] : []),
  ...(HA_ON ? ['--settings', GUARD] : []),
  ...(HA_ON && haDenied.length ? ['--disallowedTools', ...haDenied] : []),
  '--allowedTools', 'WebSearch', 'WebFetch', `Read(${PROFILE_RULE})`, `Edit(${PROFILE_RULE})`,
  ...(HA_ON ? haTools : []), ...(REMINDERS_ON ? TOOL_NAMES : []), ...KB_READ];

// What Claude sees before each message: local time and the language of the conversation.
const header = (lang, cut) => `[${nowStr()}, ${TZ}${lang ? `, speech ${lang}` : ''}${cut ? `, ${T.cut}` : ''}]`;
const nowStr = () => new Date().toLocaleString(T.locale, { timeZone: TZ, weekday: 'long', year: 'numeric',
  month: 'long', day: 'numeric', hour: '2-digit', minute: '2-digit' });

// ---- "think deeper": a one-off process on a smarter model ----
const DEEP_TIMEOUT_MS = 88_000; // the phone waits up to 95 s
const DEEP_RE = /(подумай|поразмысли|обдумай|подумать)\s+(по)?(глубже|получше|хорошенько|как следует|серь[её]зно)|глубоко подумай|think (deeper|harder|hard)/i;
const turns = []; // recent questions and answers: context for the deep mode
let deepNote = null; // note about the deep answer for the main session's next question
let deepPendingQ = null; // deep question for which Claude asked for a frame: repeated with the photo

function forgetDeep() { turns.length = 0; deepNote = null; deepPendingQ = null; }

function remember(q, a) { turns.push({ q, a }); while (turns.length > 8) turns.shift(); }

function askDeep(text, imageB64, mediaType, { lang, cut, signal, onDelta } = {}) {
  if (signal?.aborted) return Promise.reject(new Interrupted());
  return new Promise((resolve, reject) => {
    markTurn(text, lang);
    const system = systemPrompt() + '\n\n' + T.deep;
    const child = spawn('claude', claudeArgs(DEEP_MODEL, system), { cwd: WORKDIR, stdio: ['pipe', 'pipe', 'pipe'] });
    log('deep claude started, pid', child.pid, 'model', DEEP_MODEL);
    let out = '', done = false;
    const finish = (err, val) => { if (done) return; done = true; clearTimeout(timer); signal?.removeEventListener('abort', stop); child.kill(); err ? reject(err) : resolve(val); };
    const stop = () => finish(new Interrupted());
    signal?.addEventListener('abort', stop);
    const timer = setTimeout(() => finish(new Error('deep timeout')), DEEP_TIMEOUT_MS);
    child.stdout.on('data', d => {
      out += d;
      let i;
      while ((i = out.indexOf('\n')) >= 0) {
        const line = out.slice(0, i); out = out.slice(i + 1);
        let ev; try { ev = JSON.parse(line); } catch { continue; }
        textDelta(ev, onDelta);
        if (ev.type === 'result') ev.is_error ? finish(new Error(ev.result || 'claude error')) : finish(null, ev.result || '');
      }
    });
    child.stderr.on('data', d => log('deep stderr:', String(d).trim().slice(0, 300)));
    child.on('exit', () => finish(new Error('deep claude exited')));
    const content = [];
    if (imageB64) content.push({ type: 'image', source: { type: 'base64', media_type: mediaType || 'image/jpeg', data: imageB64 } });
    content.push({ type: 'text', text: header(lang, cut) + '\n' +
      (turns.length ? T.history(turns) : '') + T.question(text) });
    child.stdin.write(JSON.stringify({ type: 'user', message: { role: 'user', content } }) + '\n');
  });
}

class Interrupted extends Error { constructor() { super('interrupted'); } }
const INTERRUPT_MS = 4000;

// Text of the answer as Claude writes it; null at the end of a block (the final result comes seconds later).
function textDelta(ev, onDelta) {
  if (!onDelta || ev.type !== 'stream_event') return;
  if (ev.event.type === 'content_block_stop') onDelta(null);
  if (ev.event.delta?.type === 'text_delta') onDelta(ev.event.delta.text);
}

function startClaude() {
  const child = spawn('claude', claudeArgs(MODEL, systemPrompt()), { cwd: WORKDIR, stdio: ['pipe', 'pipe', 'pipe'] });
  proc = child;
  buf = '';
  log('claude started, pid', child.pid, 'model', MODEL);
  child.stdout.on('data', d => {
    buf += d;
    let i;
    while ((i = buf.indexOf('\n')) >= 0) {
      const line = buf.slice(0, i); buf = buf.slice(i + 1);
      if (!line.trim()) continue;
      let ev; try { ev = JSON.parse(line); } catch { continue; }
      if (pending && !pending.interrupted) textDelta(ev, pending.onDelta);
      if (ev.type === 'result' && pending) {
        const p = pending; pending = null; clearTimeout(p.timer);
        if (p.interrupted) p.reject(new Interrupted());
        else ev.is_error ? p.reject(new Error(ev.result || 'claude error')) : p.resolve(ev.result || '');
      }
    }
  });
  child.stderr.on('data', d => log('claude stderr:', String(d).trim().slice(0, 300)));
  child.on('exit', code => {
    log('claude exited', code);
    if (proc !== child) return; // the old process after a reset: leave the new one alone
    proc = null;
    if (pending) { const p = pending; pending = null; clearTimeout(p.timer); p.reject(new Error('claude exited')); }
  });
}

function ask(text, imageB64, mediaType, { lang, cut, signal, onDelta } = {}) {
  const run = () => new Promise((resolve, reject) => {
    if (signal?.aborted) return reject(new Interrupted());
    if (proc && lastAt && Date.now() - lastAt > IDLE_RESET_MS) {
      log('idle → new conversation'); const old = proc; proc = null; old.kill(); forgetDeep();
    }
    if (!proc) startClaude();
    lastAt = Date.now();
    markTurn(text, lang);
    const content = [];
    if (imageB64) content.push({ type: 'image', source: { type: 'base64', media_type: mediaType || 'image/jpeg', data: imageB64 } });
    const note = deepNote ? deepNote + '\n' : '';
    deepNote = null;
    content.push({ type: 'text', text: `${note}${header(lang, cut)} ${text}` });
    const timer = setTimeout(() => {
      pending = null; reject(new Error('timeout'));
      proc?.kill(); // the next request starts a new process
    }, TIMEOUT_MS);
    const me = pending = { resolve, reject, timer, onDelta, interrupted: false };
    // The user interrupted: Claude drops the answer but keeps the conversation. The queue moves on once it confirms.
    signal?.addEventListener('abort', () => {
      if (pending !== me) return;
      me.interrupted = true;
      markTurn('', '');
      log('interrupted');
      proc?.stdin.write(JSON.stringify({ type: 'control_request', request_id: `stop-${Date.now()}`, request: { subtype: 'interrupt' } }) + '\n');
      const child = proc;
      setTimeout(() => { if (pending === me) { log('no reply to the interrupt, restarting claude'); child?.kill(); } }, INTERRUPT_MS);
    }, { once: true });
    proc.stdin.write(JSON.stringify({ type: 'user', message: { role: 'user', content } }) + '\n');
  });
  const p = queue.then(run, run);
  queue = p.catch(() => {});
  return p;
}

// ---- photo archive ----
// Enabled by GLASSES_PHOTO_DIR. Example: 2026-12/2026-12-09_14-32-05.jpg + _journal.txt (time, file, question → answer).
function savePhoto(b64, mediaType) {
  if (!PHOTO_DIR) return null;
  try {
    const stamp = new Date().toLocaleString('sv-SE', { timeZone: TZ }).replace(' ', '_').replace(/:/g, '-');
    const dir = path.join(PHOTO_DIR, stamp.slice(0, 7));
    mkdirSync(dir, { recursive: true });
    const ext = { 'image/png': 'png', 'image/webp': 'webp', 'image/heic': 'heic' }[mediaType] || 'jpg';
    let f = path.join(dir, `${stamp}.${ext}`);
    for (let n = 2; existsSync(f); n++) f = path.join(dir, `${stamp}_${n}.${ext}`);
    writeFileSync(f, Buffer.from(b64, 'base64'));
    return f;
  } catch (e) { log('photo save:', e.message); return null; }
}

function photoNote(file, question, answer) {
  try {
    const line = `${path.basename(file)}\t${question.replace(/\s+/g, ' ').trim()}\t→ ${(answer || '—').replace(/\s+/g, ' ').trim()}\n`;
    appendFileSync(path.join(path.dirname(file), '_journal.txt'), line);
  } catch (e) { log('photo note:', e.message); }
}

function reset() { const old = proc; proc = null; old?.kill(); forgetDeep(); startClaude(); }

// ---- HTTP ----
const PAGE = readFileSync(path.join(DIR, 'index.html'), 'utf8');

function readBody(req, limit = 15e6) {
  return new Promise((resolve, reject) => {
    let size = 0; const chunks = [];
    req.on('data', c => { size += c.length; if (size > limit) { reject(new Error('too large')); req.destroy(); } else chunks.push(c); });
    req.on('end', () => resolve(Buffer.concat(chunks).toString('utf8')));
    req.on('error', reject);
  });
}
const METRICS = path.join(WORKDIR, 'battery.jsonl');
// Events by time; resending the same event (t+type) does not duplicate it.
function readMetrics() {
  if (!existsSync(METRICS)) return [];
  const seen = new Set();
  return readFileSync(METRICS, 'utf8').split('\n').filter(Boolean)
    .map((l) => { try { return JSON.parse(l); } catch { return null; } })
    .filter((e) => e && !seen.has(`${e.t}|${e.type}`) && seen.add(`${e.t}|${e.type}`))
    .sort((a, b) => a.t - b.t);
}

const sha = (v) => createHash('sha256').update(String(v)).digest();
const same = (a, b) => timingSafeEqual(sha(a), sha(b));
const bearer = (req) => (req.headers.authorization || '').replace(/^Bearer\s+/i, '');

const json = (res, code, obj) => { res.writeHead(code, { 'content-type': 'application/json; charset=utf-8' }); res.end(JSON.stringify(obj)); };

for (const sig of ['SIGTERM', 'SIGINT']) process.on(sig, () => { stopVoices(); process.exit(0); });

const handler = async (req, res) => {
  const url = new URL(req.url, 'http://x');
  // Request from HA: voice from the phone (Assist), no camera.
  const fromHa = HA_BRIDGE_PORT > 0 && req.socket.localPort === HA_BRIDGE_PORT;
  if (fromHa) {
    if (!same(bearer(req), HA_TOKEN)) return json(res, 401, { error: 'unauthorized' });
    if (!(req.method === 'POST' && ['/ask', '/tts'].includes(url.pathname))) return json(res, 404, { error: 'not found' });
  }
  if (req.method === 'GET' && url.pathname === '/') {
    res.writeHead(200, { 'content-type': 'text/html; charset=utf-8' }); return res.end(PAGE);
  }
  if (req.method === 'GET' && url.pathname === '/health') return json(res, 200, { ok: true });
  // ---- battery metrics: the phone sends events, /battery is the report ----
  if (req.method === 'GET' && url.pathname === '/battery') {
    res.writeHead(200, { 'content-type': 'text/html; charset=utf-8' });
    return res.end(readFileSync(path.join(DIR, 'battery.html')));
  }
  if (req.method === 'GET' && url.pathname === '/diary') {
    res.writeHead(200, { 'content-type': 'text/html; charset=utf-8' });
    return res.end(readFileSync(path.join(DIR, 'diary.html')));
  }
  // Everything below needs the token. Files (the APK) are opened in a browser, so they accept it in the URL.
  const isFile = req.method === 'GET' && (url.pathname === '/apk' || url.pathname.startsWith('/files/'));
  const given = bearer(req) || (isFile ? url.searchParams.get('token') || '' : '');
  if (!fromHa && TOKEN && !same(given, TOKEN)) return json(res, 401, { error: 'unauthorized' });
  // Connection check from the app and the installer.
  if (req.method === 'GET' && url.pathname === '/check') {
    return json(res, 200, { ok: true, claude: !!proc, model: MODEL, homeAssistant: HA_ON && haReady, silero: await sileroAlive(), grok: grokOn ? grokUsage() : null });
  }
  if (req.method === 'GET' && url.pathname === '/battery.json') return json(res, 200, { events: readMetrics() });
  // The home speaks in the glasses: see home-say.mjs.
  if ((DEVICE_ON || REMINDERS_ON) && req.method === 'POST' && url.pathname === '/say/wait') {
    const gone = new AbortController();
    res.on('close', () => gone.abort());
    return json(res, 200, await waitForPhrase(gone.signal));
  }
  if ((DEVICE_ON || REMINDERS_ON) && req.method === 'POST' && url.pathname === '/say/done') {
    try { const { id, ok } = JSON.parse(await readBody(req, 1e4) || '{}'); return json(res, 200, { play: claim(id, ok) }); }
    catch (e) { return json(res, 400, { error: e.message }); }
  }
  if (req.method === 'GET' && url.pathname === '/diary.json') return json(res, 200, { entries: diary.read(TZ) });
  if (req.method === 'GET' && url.pathname.startsWith('/diary/photo/')) {
    const file = diary.photoFile(decodeURIComponent(url.pathname.slice(13)));
    if (!file) return json(res, 404, { error: 'no photo' });
    const type = { jpg: 'image/jpeg', png: 'image/png', webp: 'image/webp', heic: 'image/heic' }[file.split('.').pop()];
    res.writeHead(200, { 'content-type': type, 'cache-control': 'private, max-age=86400' }); return res.end(readFileSync(file));
  }
  if (req.method === 'POST' && url.pathname === '/metrics') {
    try {
      const { events } = JSON.parse(await readBody(req, 2e6) || '{}');
      if (!Array.isArray(events)) return json(res, 400, { error: 'events required' });
      const ok = events.filter((e) => e && Number.isFinite(e.t) && typeof e.type === 'string');
      appendFileSync(METRICS, ok.map((e) => JSON.stringify({ ...e, rcv: Date.now() }) + '\n').join(''));
      deviceEvents(ok);
      return json(res, 200, { ok: true, n: ok.length });
    } catch (e) {
      return json(res, 400, { error: e.message });
    }
  }
  if (req.method === 'GET' && url.pathname === '/apk') {
    const apk = path.join(DIR, '..', 'build', 'byo-ai-glasses.apk');
    if (!existsSync(apk)) return json(res, 404, { error: 'apk not built yet' });
    res.writeHead(200, { 'content-type': 'application/vnd.android.package-archive',
      'content-disposition': 'attachment; filename="byo-ai-glasses.apk"' });
    return res.end(readFileSync(apk));
  }
  // Files from build/ (voice samples etc.): /files/<name>
  if (req.method === 'GET' && url.pathname.startsWith('/files/')) {
    const name = path.basename(decodeURIComponent(url.pathname.slice(7)));
    const f = path.join(DIR, '..', 'build', name);
    if (!name || !existsSync(f)) return json(res, 404, { error: 'no file' });
    const type = { mp3: 'audio/mpeg', wav: 'audio/wav', svg: 'image/svg+xml', html: 'text/html; charset=utf-8', png: 'image/png' }[name.split('.').pop()] || 'application/octet-stream';
    res.writeHead(200, { 'content-type': type }); return res.end(readFileSync(f));
  }
  try {
    if (req.method === 'POST' && url.pathname === '/ask') {
      const { text, image, media_type, lang: tag, stream, cut } = JSON.parse(await readBody(req) || '{}');
      if (!text?.trim()) return json(res, 400, { error: 'text required' });
      const lang = /^[a-z]{2,3}(-[a-z0-9]{2,8}){0,3}$/i.test(tag || '') ? tag : '';
      const t0 = Date.now();
      const photo = image ? savePhoto(image, media_type) : null;
      let q = text.trim();
      if (fromHa) q = `${T.fromHa} ${q}`;
      let deep = DEEP_RE.test(q);
      if (deepPendingQ && image) { q = deepPendingQ; deep = true; } // the frame for a deep question
      deepPendingQ = null;
      // Streaming: sentences go out as they are ready, one JSON per line, then the usual answer.
      // Closing the connection midway means that the user interrupted.
      const stop = new AbortController();
      let speech = null, firstMs = null;
      if (stream === true) {
        res.writeHead(200, { 'content-type': 'application/x-ndjson; charset=utf-8', 'cache-control': 'no-store' });
        res.on('close', () => { if (!res.writableEnded) stop.abort(); });
        speech = new SpeechStream((s) => { firstMs ??= Date.now() - t0; res.write(JSON.stringify({ text: s }) + '\n'); });
      }
      const opts = { lang, cut: cut === true, signal: stop.signal, onDelta: speech && ((d) => speech.push(d)) };
      let answer;
      if (deep) {
        // Through the shared queue, so the note reaches the main session before the next question.
        const run = () => askDeep(q, image, media_type, opts);
        const p = queue.then(run, run); queue = p.catch(() => {});
        answer = await p;
        deepNote = T.deepNote(DEEP_MODEL, q, answer);
      } else {
        answer = await ask(q, image, media_type, opts);
      }
      // "Молчу"/"silent" = not addressed to Claude: return an empty answer and the phone says nothing.
      if (/^\s*(молчу|silent)[.!]?\s*$/i.test(answer)) answer = '';
      const need_camera = /\[(КАМЕРА|CAMERA)\]\s*$/i.test(answer);
      if (need_camera) {
        answer = '';
        if (deep) { deepPendingQ = q; deepNote = null; }
      }
      if (speech && answer) answer = speech.end(answer);
      const ms = Date.now() - t0;
      if (answer) remember(q, answer);
      if (photo) photoNote(photo, text, answer);
      if (answer) diary.write({ q: text.trim(), a: answer, photo, via: fromHa ? 'home' : undefined, deep: deep || undefined });
      log(`ask${deep ? ' DEEP' : ''} ${ms}ms${firstMs == null ? '' : ` (first ${firstMs}ms)`}${cut ? ' cut' : ''}${image ? ' +img' : ''}: ${text.slice(0, 80)} → ${answer.slice(0, 80)}`);
      if (stream === true) return res.end(JSON.stringify({ answer, ms, need_camera }) + '\n');
      return json(res, 200, { answer, ms, need_camera });
    }
    if (req.method === 'POST' && url.pathname === '/tts') {
      const { text, voice, lang, stream } = JSON.parse(await readBody(req, 1e5) || '{}');
      if (!text?.trim()) return json(res, 400, { error: 'text required' });
      if (!TTS_ON) return json(res, 503, { error: 'tts off' });
      const phrase = text.trim().slice(0, 2000);
      const t0 = Date.now();
      const stop = new AbortController(); // the phone hung up: do not make the rest
      res.on('close', () => { if (!res.writableEnded) stop.abort(); });
      try {
        const { engine, pcm, mp3 } = await speak(phrase, { voice, lang: typeof lang === 'string' ? lang : '', signal: stop.signal, whole: stream !== true });
        const first = Date.now() - t0;
        let bytes = 0;
        if (pcm && stream === true) {
          res.writeHead(200, { 'content-type': `audio/pcm;rate=${RATE}`, 'x-tts-engine': engine, 'cache-control': 'no-store' });
          for await (const piece of pcm) { bytes += piece.length; if (!res.write(piece)) await once(res, 'drain', { signal: stop.signal }); }
          res.end();
        } else {
          const audio = mp3 ?? await toWav(pcm);
          bytes = audio.length;
          res.writeHead(200, { 'content-type': mp3 ? 'audio/mpeg' : 'audio/wav', 'content-length': bytes, 'x-tts-engine': engine });
          res.end(audio);
        }
        log(`tts ${engine} ${voice || ''} first ${first}ms, all ${Date.now() - t0}ms ${bytes}b: ${phrase.slice(0, 60)}`);
        return;
      } catch (e) {
        if (stop.signal.aborted) return log(`tts dropped by the phone after ${Date.now() - t0}ms`);
        log(`tts error ${Date.now() - t0}ms`, e.message);
        // Mid-stream there is no way to report an error but to break the connection: the phone then says the phrase.
        if (res.headersSent) return res.destroy();
        return json(res, 502, { error: e.message });
      }
    }
    if (req.method === 'POST' && url.pathname === '/reset') { reset(); return json(res, 200, { ok: true }); }
    json(res, 404, { error: 'not found' });
  } catch (e) {
    log('error', e.message);
    if (res.destroyed) return;
    if (res.headersSent) return res.end(JSON.stringify({ error: e.message }) + '\n');
    json(res, 500, { error: e.message });
  }
};
if (HA_BRIDGE_PORT) http.createServer(handler).listen(HA_BRIDGE_PORT, process.env.HA_BRIDGE_HOST || '127.0.0.1', () => log(`HA bridge :${HA_BRIDGE_PORT}`));
http.createServer(handler).listen(PORT, HOST, async () => { log(`listening ${HOST}:${PORT}${TOKEN ? '' : ' (NO TOKEN)'}`); await loadHaTools(); await startReminders({ log, words: T.reminder, speak: sayOwn, isTalking }); startClaude(); startVoices(log, T.filler); if (DEVICE_ON) startDevice(log, readMetrics()); startSay(log); });
