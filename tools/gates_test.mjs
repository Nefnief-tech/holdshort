// node tools/gates_test.mjs
import assert from 'node:assert';
import { locate, names } from '../app/src/main/assets/map/gates.js';

const has = (ref, ...gates) => gates.forEach((g) => assert(names(ref).has(g), `${ref} should include ${g}: ${[...names(ref)]}`));
has('C39-C42', 'C39', 'C40', 'C42');
has('D53/D54', 'D53', 'D54');
has('B/C30-B/C33', 'B30', 'C31', 'B33');
has('Gate B 07', 'B7');
has('B-12', 'B12');
has('A22a', 'A22A');
assert(!names('C39-C42').has('B40'));
assert.equal(names('').size, 0);
assert.equal(names(undefined).size, 0);
const gates = [{ ref: 'B12', at: [8.5, 50] }, { ref: 'B10-B14', at: [8.51, 50] }, { ref: '8', at: [8.5, 50] }, { ref: '8', at: [8.52, 50] }];
assert.deepEqual(locate(gates, 'B12').at, [8.5, 50]);
assert.deepEqual(locate(gates, 'B13').at, [8.51, 50]);
assert.equal(locate(gates, '8'), null, 'two terminals have a gate 8');
assert.equal(locate(gates, 'Z1'), null);
console.log('gates ok');
