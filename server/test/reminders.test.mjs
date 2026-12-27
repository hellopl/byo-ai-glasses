// node server/test/reminders.test.mjs
import assert from 'node:assert';
import { existsSync, mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { startReminders, answer, all, local } from '../reminders.mjs';

const file = path.join(mkdtempSync(path.join(tmpdir(), 'rem-')), 'r.json');
writeFileSync(file, JSON.stringify([{ id: 4, at: Date.now() - 3_600_000, text: 'missed while off' }]));
const spoken = [], pushed = []; let worn = true, talking = false;
await startReminders({
  test: true, file, log: () => {}, words: { title: 'T', phrase: (t) => `R: ${t}`, late: (t) => `LATE: ${t}` },
  speak: async (id, t) => { if (worn) spoken.push(t); return worn; }, push: async (t) => { pushed.push(t); return true; }, isTalking: () => talking,
});
const call = (name, args) => { const r = answer({ method: 'tools/call', params: { name, arguments: args } }); return [r.content[0].text, !!r.isError]; };

await sleep(100);
assert.deepEqual(spoken, ['LATE: missed while off']);

assert.match(call('set', { text: ' take the  pizza out ', in_minutes: 0.005 })[0], /^Set #1 .*: take the pizza out/);
await sleep(500);
assert.equal(spoken.at(-1), 'R: take the pizza out');
assert.deepEqual(JSON.parse(readFileSync(file)), [], 'gone from the file');

worn = false; call('set', { text: 'tea', in_minutes: 0.002 }); await sleep(400);
assert.deepEqual(pushed, ['tea'], 'not worn: to the phone');

worn = true; talking = true; call('set', { text: 'later', in_minutes: 0.002 }); await sleep(500);
assert.notEqual(spoken.at(-1), 'R: later', 'not over a conversation');
talking = false; await sleep(2200); assert.equal(spoken.at(-1), 'R: later');

for (const bad of [{ text: 'x' }, { text: '', in_minutes: 5 }, { text: 'x', in_minutes: 5, at: '2099-01-01T10:00' }, { text: 'x', in_minutes: -1 },
  { text: 'x', at: '2020-01-01T10:00' }, { text: 'x', at: 'tomorrow' }, { text: 'x', in_minutes: 'abc' }]) assert.equal(call('set', bad)[1], true, JSON.stringify(bad));
call('set', { text: 'b', in_minutes: 90 }); call('set', { text: 'a', in_minutes: 30 });
assert.deepEqual(all().map((r) => r.text), ['a', 'b']);
assert.match(call('cancel', { id: all()[0].id })[0], /Cancelled/); assert.equal(call('cancel', { id: 77 })[1], true);
assert.equal(all().length, 1); assert.ok(existsSync(file));

const iso = (s, z) => new Date(local(s, z)).toISOString();
assert.equal(iso('2026-12-27T18:30', 'Europe/Warsaw'), '2026-12-27T17:30:00.000Z');
assert.equal(iso('2027-07-01T08:00', 'Europe/Warsaw'), '2027-07-01T06:00:00.000Z');
assert.equal(iso('2027-03-28T03:30', 'Europe/Warsaw'), '2027-03-28T01:30:00.000Z', 'the night of the clock change');
const url = process.env.GLASSES_REMINDERS_URL;
assert.equal((await fetch(url, { method: 'POST', body: '{}' })).status, 401);
console.log('ok'); process.exit(0);
