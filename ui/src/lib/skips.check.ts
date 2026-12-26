// Self-check for which skip reasons still hold (`skips.ts`).
import { liveReasons } from './skips.ts';

function ok(cond: boolean, what: string): void {
	if (!cond) throw new Error(`FAIL: ${what}`);
}

const asked = { a: 'offline', b: 'explicit', c: 'unavailable' } as const;
ok(liveReasons(asked, true) === asked, 'offline: every reason holds');
ok(Object.keys(liveReasons(asked, false)).join() === 'b,c', 'back online: only the offline ones go');
const same = { b: 'explicit' } as const;
ok(liveReasons(same, false) === same, 'nothing to drop: the same object, so nothing re-renders');

console.log('skips checks passed');
