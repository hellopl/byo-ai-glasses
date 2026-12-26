// The voice of the answers: Silero (local), Grok TTS (xAI cloud, paid) or Gemini TTS (through Home Assistant).
// speak() returns audio as soon as its first piece is ready. Silero and Grok give raw PCM piece by piece, so
// the phone starts playing while the rest is still being made; Gemini gives one mp3 file.
// If Grok does not answer in time, Silero says the phrase (Russian only); otherwise the phone's own voice does.
import { spawn } from 'node:child_process';
import { existsSync, readFileSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { DIR, HA_BASE, HA_KEY, HA_ON } from './config.mjs';

const env = process.env;
export const RATE = 24000; // Hz, mono, 16 bit: both PCM engines
const HA_ENGINE = env.GLASSES_TTS_ENGINE || 'tts.google_ai_tts';
export const TTS_ON = HA_ENGINE !== 'off';
const HA_TTS_ON = TTS_ON && HA_ON;
// Male by default, to match the phone's fallback voice.
const DEFAULT_VOICE = env.GLASSES_TTS_VOICE || 'eugene';
const GEMINI_DEFAULT = 'charon';
const RUSSIAN = /[а-яё]/i;

let log = console.log;
const defer = (ms) => { const c = new AbortController(); const t = setTimeout(() => c.abort(new Error(`no sound in ${ms} ms`)), ms); return { signal: c.signal, clear: () => clearTimeout(t) }; };

/** Waits for the first piece, so that a failure before any sound can still be handled by another voice. */
async function primed(source) {
  const it = source[Symbol.asyncIterator]();
  const first = await it.next();
  if (first.done) throw new Error('no audio');
  return (async function* () {
    try {
      yield first.value;
      for (let n = await it.next(); !n.done; n = await it.next()) yield n.value;
    } finally { await it.return?.(); }
  })();
}

async function pcmFrom(url, init, { signal, firstMs }) {
  const wait = defer(firstMs);
  try {
    const r = await fetch(url, { ...init, method: 'POST', signal: AbortSignal.any([signal, wait.signal]) });
    if (!r.ok) throw new Error(`HTTP ${r.status} ${(await r.text()).slice(0, 200)}`);
    return await primed(r.body);
  } finally { wait.clear(); }
}

// ---- Silero: a Python worker keeps the model in memory. Without the venv and the model there is no voice. ----
const SILERO_DIR = path.join(DIR, 'silero');
const SILERO_PY = path.join(SILERO_DIR, '.venv/bin/python');
const SILERO_URL = `http://127.0.0.1:${env.SILERO_PORT || 8788}`;
const SILERO_VOICES = new Set(['eugene', 'aidar', 'baya', 'kseniya', 'xenia']);
const sileroInstalled = existsSync(SILERO_PY);
let silero = null;

export async function sileroAlive() {
  try { return (await fetch(SILERO_URL + '/health', { signal: AbortSignal.timeout(1500) })).ok; } catch { return false; }
}
async function startSilero() {
  if (!TTS_ON || !sileroInstalled) return;
  if (await sileroAlive()) { log('silero: already running'); return; }
  silero = spawn(SILERO_PY, ['-I', path.join(SILERO_DIR, 'worker.py')], { stdio: ['ignore', 'pipe', 'pipe'] });
  const out = (d) => String(d).split('\n').filter((l) => l && !/Warning|warn\(|NNPACK|symbols\[3:\]/.test(l)).forEach((l) => log(l));
  silero.stdout.on('data', out); silero.stderr.on('data', out);
  silero.on('exit', (code) => { log('silero exited', code); silero = null; setTimeout(startSilero, 5000); });
}
const sayBySilero = (text, speaker, signal, cut = true) => pcmFrom(SILERO_URL + '/tts', {
  headers: { 'content-type': 'application/json' }, body: JSON.stringify({ text, speaker, stream: true, cut }),
}, { signal, firstMs: 30_000 });

// ---- Grok TTS: https://docs.x.ai/developers/model-capabilities/audio/text-to-speech ----
// Paid by the character ($15 per million in December 2026), so there is a monthly limit; over it Silero speaks.
const GROK_KEY = env.XAI_API_KEY || '';
const GROK_URL = env.GROK_TTS_URL || 'https://api.grok.com/v1/tts';
const GROK_VOICES = new Set(['rex', 'leo', 'sal', 'ara', 'eve']);
const GROK_FIRST_MS = 2500; // Silero needs about a second more, and the phone gives up after 10 s
const GROK_MONTH_CHARS = Number(env.GROK_TTS_MONTH_CHARS || 200_000);
const GROK_LANGS = ['ar-EG', 'ar-SA', 'ar-AE', 'bn', 'zh', 'en', 'fr', 'de', 'hi', 'id', 'it', 'ja', 'ko', 'pt-BR', 'pt-PT', 'ru', 'es-MX', 'es-ES', 'tr', 'vi'];
export const grokOn = TTS_ON && !!GROK_KEY;
const USAGE = path.join(DIR, 'workdir', 'grok-tts.json');
const month = () => new Date().toISOString().slice(0, 7);
let failures = 0, restUntil = 0;

export function grokUsage() {
  let u = {};
  try { u = JSON.parse(readFileSync(USAGE, 'utf8')); } catch { /* the first use */ }
  return { month: month(), chars: u.month === month() ? u.chars : 0, limit: GROK_MONTH_CHARS };
}
export function grokLang(tag = '') {
  const low = tag.toLowerCase();
  return GROK_LANGS.find((l) => l.toLowerCase() === low) || GROK_LANGS.find((l) => l === low.split('-')[0]) || 'auto';
}
async function sayByGrok(text, voice, lang, signal) {
  if (!GROK_KEY) throw new Error('no XAI_API_KEY');
  if (Date.now() < restUntil) throw new Error('resting after failures');
  const used = grokUsage();
  if (used.chars + text.length > used.limit) throw new Error(`monthly limit of ${used.limit} characters`);
  try {
    const audio = await pcmFrom(GROK_URL, {
      headers: { authorization: `Bearer ${GROK_KEY}`, 'content-type': 'application/json' },
      body: JSON.stringify({
        text: text.replace(/[[\]<>]/g, ' '), // these would be read as speech tags
        voice_id: voice, language: grokLang(lang), text_normalization: true, optimize_streaming_latency: 1,
        output_format: { codec: 'pcm', sample_rate: RATE },
      }),
    }, { signal, firstMs: GROK_FIRST_MS });
    failures = 0;
    writeFileSync(USAGE, JSON.stringify({ month: used.month, chars: grokUsage().chars + text.length }));
    return audio;
  } catch (e) {
    // Three failures in a row: five minutes of Silero at once instead of waiting for Grok every time.
    if (!signal.aborted && ++failures >= 3) { failures = 0; restUntil = Date.now() + 5 * 60_000; }
    throw e;
  }
}

// ---- Gemini TTS through Home Assistant ----
// No "language": google_ai_tts returns 500 with it, and Gemini takes the language from the text.
async function sayByGemini(text, voice, signal) {
  if (!HA_TTS_ON) throw new Error('gemini tts off');
  const both = AbortSignal.any([signal, AbortSignal.timeout(20_000)]);
  const authorization = `Bearer ${HA_KEY}`;
  const r = await fetch(HA_BASE + '/api/tts_get_url', {
    method: 'POST', signal: both, headers: { authorization, 'content-type': 'application/json' },
    body: JSON.stringify({ engine_id: HA_ENGINE, message: text, options: { voice } }),
  });
  if (!r.ok) throw new Error(`tts_get_url HTTP ${r.status}`);
  const { path: audioPath } = await r.json();
  if (!audioPath) throw new Error('tts_get_url: no path');
  // HA generates the audio on the first request and caches it: repeating the phrase takes ~20 ms.
  const a = await fetch(HA_BASE + audioPath, { signal: both, headers: { authorization } });
  if (!a.ok) throw new Error(`tts audio HTTP ${a.status}`);
  return Buffer.from(await a.arrayBuffer());
}

/**
 * Says [text]. → { engine, pcm } (pieces of raw audio) or { engine, mp3 } (a file). Throws when no server
 * voice can say it: then the phone does. [whole]: nobody listens before the end, so better intonation matters more.
 */
export async function speak(text, { voice, lang, signal, whole = false }) {
  const v = /^[a-z]{3,20}$/.test(voice || '') ? voice : DEFAULT_VOICE;
  if (GROK_VOICES.has(v)) {
    try {
      return { engine: 'grok', pcm: await sayByGrok(text, v, lang, signal) };
    } catch (e) {
      if (signal.aborted || !sileroInstalled || !RUSSIAN.test(text)) throw e;
      log('grok tts:', e.message, '→ silero');
      return { engine: 'silero', pcm: await sayBySilero(text, v === 'ara' || v === 'eve' ? 'xenia' : 'eugene', signal, !whole) };
    }
  }
  if (SILERO_VOICES.has(v)) {
    if (!RUSSIAN.test(text)) throw new Error('this voice speaks Russian only');
    return { engine: 'silero', pcm: await sayBySilero(text, v, signal, !whole) };
  }
  return { engine: 'gemini', mp3: await sayByGemini(text, v, signal) };
}

/** Raw audio → a wav file, for clients that do not stream (Home Assistant, older apps). */
export async function toWav(pieces) {
  const parts = [];
  for await (const p of pieces) parts.push(p);
  const data = Buffer.concat(parts);
  const h = Buffer.alloc(44);
  h.write('RIFF', 0); h.writeUInt32LE(36 + data.length, 4); h.write('WAVEfmt ', 8);
  h.writeUInt32LE(16, 16); h.writeUInt16LE(1, 20); h.writeUInt16LE(1, 22);
  h.writeUInt32LE(RATE, 24); h.writeUInt32LE(RATE * 2, 28); h.writeUInt16LE(2, 32); h.writeUInt16LE(16, 34);
  h.write('data', 36); h.writeUInt32LE(data.length, 40);
  return Buffer.concat([h, data]);
}

/** Starts the local voice; puts the app's filler phrase into HA's cache if Gemini is the default voice. */
export function startVoices(logger, filler) {
  log = logger;
  startSilero();
  if (grokOn) { const u = grokUsage(); log(`grok tts: on, ${u.chars} of ${u.limit} characters used this month`); }
  if (HA_TTS_ON && !SILERO_VOICES.has(DEFAULT_VOICE) && !GROK_VOICES.has(DEFAULT_VOICE)) {
    sayByGemini(filler, GEMINI_DEFAULT, new AbortController().signal).then(() => log('tts warm'), (e) => log('tts warm error', e.message));
  }
}
export const stopVoices = () => silero?.kill();
