// Self-check for the waits of a search YouTube doesn't answer (`searchwait.ts`).
import { FIRST_WAIT, nextWait } from './searchwait.ts';

const waits = [FIRST_WAIT];
while (waits.length < 8) waits.push(nextWait(waits.at(-1)!));
const got = waits.map((w) => w / 1000).join(' ');
if (got !== '5 10 20 40 60 60 60 60') throw new Error(`FAIL: waits are ${got}`);
if (nextWait(0) !== FIRST_WAIT) throw new Error('FAIL: asked at once, then the first wait');
console.log('searchwait.check: ok');
