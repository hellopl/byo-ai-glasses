// node server/test/home-say.test.mjs
import assert from 'node:assert';
import { setTimeout as sleep } from 'node:timers/promises';
import { say, waitForPhrase, claim, reportTo } from '../home-say.mjs';

const said = [];
reportTo(async (id, ok) => { said.push([id, ok]); });
const poll = () => { const c = new AbortController(); return { got: waitForPhrase(c.signal), stop: () => c.abort() }; };

let p = poll();
say('a', 'Стирка готова');
assert.deepEqual(await p.got, { id: 'a', text: 'Стирка готова' });
assert.equal(claim('a', true), true);
assert.equal(claim('a', true), false, 'only once');

say('b', 'between two requests'); await sleep(200); p = poll();
assert.equal((await p.got).id, 'b');
assert.equal(claim('b', false), false, 'the app cannot speak');

say('c', 'nobody is there'); await sleep(3200);
p = poll(); assert.equal(await Promise.race([p.got, sleep(100, 'waiting')]), 'waiting', 'an old phrase is not handed over'); p.stop();
assert.deepEqual(await p.got, {});

p = poll(); say('d', 'taken, and then silence'); await p.got; await sleep(12_100);
assert.equal(claim('d', true), false, 'too late to say it');
assert.deepEqual(said, [['a', true], ['b', false], ['c', false], ['d', false]]);
console.log('ok'); process.exit(0);
