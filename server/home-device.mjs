// The glasses as a device in Home Assistant: battery, worn or not, in the case, talking.
// GLASSES_HA_DEVICE=1 turns it on. It needs Home Assistant (HA_URL or the add-on) with the MQTT integration:
// the entities are announced through MQTT discovery, published by Home Assistant's own mqtt.publish action.
import { HA_BASE, HA_KEY, HA_ON, LANG, on } from './config.mjs';

export const DEVICE_ON = HA_ON && on(process.env.GLASSES_HA_DEVICE);
const TOPIC = 'ai-glasses/state';
const LOST_MS = 3 * 60_000; // the link flickers for seconds; longer than this, nobody knows whether they are worn

export const START = { battery: null, worn: null, inCase: null, connected: null, talking: false, thermal: null, updated: 0, lostAt: 0 };

/** The state after one event of the app. Events that arrive late, after newer ones, change nothing. */
export function next(s, e) {
  if (e.t < s.updated) return s;
  const n = { ...s, updated: e.t };
  if (e.type === 'talk_start') n.talking = true;
  if (e.type === 'talk_end' || e.type === 'app_start') n.talking = false;
  if (e.type !== 'state') return n;
  if (e.don === 'UNKNOWN' && e.hinge === 'UNKNOWN') return n; // the app has just started and knows nothing yet
  n.connected = e.link === 'CONNECTED';
  // Without a link the SDK repeats the last known values: they are not news.
  if (!n.connected) { n.lostAt = s.lostAt || e.t; return n; }
  n.lostAt = 0;
  if (Number.isFinite(e.battery)) n.battery = e.battery;
  if (e.thermal && e.thermal !== 'UNKNOWN') n.thermal = e.thermal;
  n.worn = e.don === 'DONNED';
  // Folded glasses may lie on a table just as well: it is the case that charges them.
  if (n.worn || e.hinge === 'OPEN') n.inCase = false;
  else if (e.hinge === 'CLOSED' && e.charging === 'CHARGING') n.inCase = true;
  return n;
}

/** What is published at the moment [now]. */
export function view(s, now) {
  const lost = s.lostAt && now - s.lostAt >= LOST_MS;
  const flag = (v) => (v === null ? null : v ? 'ON' : 'OFF');
  return {
    battery: s.battery,
    // In the case they are certainly not worn, even with no link.
    worn: lost && !s.inCase ? null : flag(s.worn && !lost),
    in_case: flag(s.inCase),
    connected: flag(s.connected),
    talking: flag(s.talking),
    thermal: s.thermal?.toLowerCase() ?? null,
    updated: s.updated ? new Date(s.updated).toISOString() : null,
  };
}

const NAMES = {
  en: { device: 'AI glasses', battery: 'Battery', worn: 'Worn', in_case: 'In the case', connected: 'Phone link', talking: 'Conversation', thermal: 'Heat', updated: 'Last data' },
  ru: { device: 'Очки', battery: 'Заряд', worn: 'Надеты', in_case: 'В кейсе', connected: 'Связь с телефоном', talking: 'Разговор', thermal: 'Нагрев', updated: 'Последние данные' },
}[LANG];
const ENTITIES = [
  ['sensor', 'battery', { device_class: 'battery', unit_of_measurement: '%', state_class: 'measurement' }],
  ['binary_sensor', 'worn', { icon: 'mdi:glasses' }],
  ['binary_sensor', 'in_case', { icon: 'mdi:package-variant-closed' }],
  ['binary_sensor', 'connected', { device_class: 'connectivity', entity_category: 'diagnostic' }],
  ['binary_sensor', 'talking', { icon: 'mdi:account-voice' }],
  ['sensor', 'thermal', { icon: 'mdi:thermometer', entity_category: 'diagnostic' }],
  ['sensor', 'updated', { device_class: 'timestamp', entity_category: 'diagnostic' }],
];

let log = console.log;
async function publish(topic, payload) {
  const r = await fetch(HA_BASE + '/api/services/mqtt/publish', {
    method: 'POST', signal: AbortSignal.timeout(10_000),
    headers: { authorization: `Bearer ${HA_KEY}`, 'content-type': 'application/json' },
    body: JSON.stringify({ topic, payload: JSON.stringify(payload), retain: true }),
  });
  if (!r.ok) throw new Error(`mqtt.publish HTTP ${r.status}`);
}

async function announce() {
  const device = { identifiers: ['ai_glasses'], name: NAMES.device, manufacturer: 'BYO AI Glasses' };
  for (const [kind, key, extra] of ENTITIES) {
    await publish(`homeassistant/${kind}/ai_glasses/${key}/config`, {
      name: NAMES[key], unique_id: `ai_glasses_${key}`, default_entity_id: `${kind}.glasses_${key}`,
      state_topic: TOPIC, value_template: `{{ value_json.${key} }}`, device, ...extra,
    });
  }
}

let state = START, sent = '', announced = false, busy = false, again = false, timer = null;
// One at a time and always the latest state; after a failure it tries again in a minute.
async function push() {
  if (busy) { again = true; return; }
  busy = true;
  clearTimeout(timer);
  try {
    if (!announced) { await announce(); announced = true; log('glasses device in Home Assistant: announced'); }
    const now = Date.now();
    const { updated, ...facts } = view(state, now);
    if (JSON.stringify(facts) !== sent) {
      await publish(TOPIC, { ...facts, updated });
      sent = JSON.stringify(facts);
    }
    if (state.lostAt && now - state.lostAt < LOST_MS) timer = setTimeout(push, state.lostAt + LOST_MS - now + 500);
  } catch (e) {
    log('glasses device:', e.message);
    timer = setTimeout(push, 60_000);
  } finally {
    busy = false;
    if (again) { again = false; push(); }
  }
}

const take = (events) => { for (const e of [...events].sort((a, b) => a.t - b.t)) state = next(state, e); };

/** A conversation with Claude is going on, as far as the app has told. */
export const isTalking = () => state.talking;

/** Starts from what the app has already told. */
export function startDevice(logger, events) {
  if (!DEVICE_ON) return;
  log = logger;
  take(events);
  push();
}
export function deviceEvents(events) {
  take(events);
  if (DEVICE_ON) push();
}
