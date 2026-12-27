// The home speaks in the glasses: Home Assistant fires the event `glasses_say` {id, text}, the app on the phone keeps
// a request open while the glasses are worn (POST /say/wait), gets the phrase and says it in its natural voice.
// The outcome goes back as the event `glasses_said` {id, ok}. On together with GLASSES_HA_DEVICE.
import { setTimeout as sleep } from 'node:timers/promises';
import { HA_BASE, HA_KEY } from './config.mjs';
import { DEVICE_ON } from './home-device.mjs';

export const POLL_MS = 50_000;
const REACH_MS = 3000; // the app is between two requests: wait this long for the next one
const VALID_MS = 12_000; // an old phrase must not come out of a network that has just woken up

let log = console.log;
let report = async (id, ok) => {
  const r = await fetch(HA_BASE + '/api/events/glasses_said', {
    method: 'POST', signal: AbortSignal.timeout(5000),
    headers: { authorization: `Bearer ${HA_KEY}`, 'content-type': 'application/json' }, body: JSON.stringify({ id, ok }),
  });
  if (!r.ok) throw new Error(`HTTP ${r.status}`);
};
let phone = null; // the open request of the app: a function that answers it
let phrase = null; // the one on its way: {id, text, at, handed}

function finish(ok) {
  const { id, text, at, done } = phrase;
  phrase = null;
  log(`say in the glasses: ${ok ? 'taken' : 'nobody to say it'} in ${Date.now() - at}ms: ${text.slice(0, 60)}`);
  if (done) done(ok);
  else report(id, ok).catch((e) => log('glasses_said:', e.message));
}
function hand() {
  if (!phone || !phrase || phrase.handed) return;
  phrase.handed = true;
  phone({ id: phrase.id, text: phrase.text });
}

/** Says a phrase of the server itself, after the one on its way. Resolves with true if the app took it. */
export async function sayOwn(id, text) {
  while (phrase) await sleep(500);
  return new Promise((done) => say(id, text, done));
}

/** A phrase from the home. Home Assistant sends them one at a time; a new one replaces a stuck one. */
export function say(id, text, done) {
  if (phrase) finish(false);
  const me = phrase = { id: String(id), text: String(text).slice(0, 500), at: Date.now(), handed: false, done };
  hand();
  setTimeout(() => { if (phrase === me && !me.handed) finish(false); }, REACH_MS);
  setTimeout(() => { if (phrase === me) finish(false); }, VALID_MS);
}

/** The app waits for a phrase. Resolves with it, or with {} after a while: then the app asks again. */
export function waitForPhrase(signal) {
  return new Promise((resolve) => {
    phone?.({}); // one phone; its older request is dead
    const answer = (v) => { clearTimeout(timer); if (phone === answer) phone = null; resolve(v); };
    const timer = setTimeout(answer, POLL_MS, {});
    signal.addEventListener('abort', () => answer({}), { once: true });
    phone = answer;
    hand();
  });
}

/** The app has the sound ready ([ok]) or cannot speak. True: the phrase is still wanted, say it. */
export function claim(id, ok) {
  if (!phrase || phrase.id !== String(id)) return false;
  finish(ok === true);
  return ok === true;
}

function connect(attempt = 0) {
  const base = HA_BASE.replace(/^http/, 'ws');
  const ws = new WebSocket(base.endsWith('/core') ? base + '/websocket' : base + '/api/websocket');
  let ping = null, alive = true;
  ws.onmessage = ({ data }) => {
    const m = JSON.parse(data);
    alive = true;
    if (m.type === 'auth_required') ws.send(JSON.stringify({ type: 'auth', access_token: HA_KEY }));
    if (m.type === 'auth_invalid') log('home speaks: Home Assistant refused the token');
    if (m.type === 'auth_ok') {
      ws.send(JSON.stringify({ id: 1, type: 'subscribe_events', event_type: 'glasses_say' }));
      let n = 1;
      ping = setInterval(() => {
        if (!alive) return ws.close();
        alive = false;
        ws.send(JSON.stringify({ id: ++n, type: 'ping' }));
      }, 30_000);
    }
    if (m.type === 'result' && m.id === 1) { attempt = 0; log(m.success ? 'home speaks: listening' : `home speaks: ${m.error?.message}`); }
    const d = m.type === 'event' && m.event?.data;
    if (d?.id && d.text) say(d.id, d.text);
  };
  ws.onerror = () => {};
  ws.onclose = () => { clearInterval(ping); setTimeout(connect, Math.min(60_000, 2000 * 2 ** attempt), attempt + 1); };
}

export function startSay(logger) {
  log = logger;
  if (DEVICE_ON) connect();
}
/** For the test. */
export function reportTo(fn, logger = () => {}) { report = fn; log = logger; }
