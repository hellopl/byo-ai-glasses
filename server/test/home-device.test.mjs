// node server/test/home-device.test.mjs
import assert from 'node:assert';
import { next, view, START } from '../home-device.mjs';

const S=(t,o)=>({t,type:'state',link:'CONNECTED',don:'DOFFED',hinge:'CLOSED',charging:'NOT_CHARGING',thermal:'NONE',battery:50,...o});
const run=(...e)=>e.reduce(next,START);
const v=(s,n)=>view(s,n);
assert.equal(v(run(S(1,{don:'DONNED',hinge:'OPEN'})),2).worn,'ON');
assert.equal(v(run(S(1,{})),2).in_case,null,'folded on a table: not known to be in the case');
let c=run(S(1,{don:'DONNED',hinge:'OPEN'}),S(2,{})); assert.equal(v(c,3).in_case,'OFF');
c=[S(3,{charging:'CHARGING'}),S(4,{})].reduce(next,c); assert.equal(v(c,5).in_case,'ON','the pulse ends, still in the case');
let d=next(c,S(6,{link:'DISCONNECTED'})); assert.equal(v(d,1e9).in_case,'ON'); assert.equal(v(d,1e9).worn,'OFF');
let w=[S(1,{don:'DONNED',hinge:'OPEN'}),S(10,{link:'DISCONNECTED',don:'DONNED',hinge:'OPEN'})].reduce(next,START);
assert.equal(v(w,1000).worn,'ON','a flicker'); assert.equal(v(w,10+200000).worn,null,'lost for long'); assert.equal(next(w,S(5,{})),w,'late event');
assert.equal(next(w,{t:11,type:'talk_start'}).talking,true);
console.log('unit ok')
