// node tools/lights_test.mjs
import assert from 'node:assert';
import { lights, runways } from '../app/src/main/assets/map/lights.js';

// One runway in two pieces with differently written names, another with the same name elsewhere, and a stub.
const found = runways([
  { ref: '07C/25C', line: [[8.53, 50.03], [8.55, 50.035]] },
  { ref: '7C/25C', line: [[8.5495, 50.0349], [8.58, 50.043]] },
  { ref: '07C/25C', line: [[8.7, 50.03], [8.73, 50.03]] },
  { ref: null, line: [[8.5, 50], [8.501, 50]] },
]);
assert.equal(found.length, 2);
assert.deepEqual(new Set(found[0].map(String)), new Set(['8.53,50.03', '8.58,50.043']));

const lamps = lights([[0, 0], [0.03, 0]]);
const of = (color) => lamps.filter((l) => l.color === color);
assert.equal(of('green').length, 18);
assert.equal(of('red').length, 18);
// Green outside, red inside, and nothing far from the runway.
assert(of('green').every((l) => l.at[0] < 0 || l.at[0] > 0.03));
assert(of('red').every((l) => l.at[0] > 0 && l.at[0] < 0.03));
assert(lamps.every((l) => Math.abs(l.at[1]) < 0.0003 && l.at[0] > -0.004 && l.at[0] < 0.034));
console.log('lights ok');
