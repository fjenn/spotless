// Self-check for `importbar.ts`. Plain node, like the other checks here:
//
//     node --experimental-strip-types ui/src/lib/importbar.check.ts
//
// Prints "ok" and exits 0, or throws on the first broken invariant. Not imported by the app.
import { importBar } from './importbar.ts';
import type { ImportSnapshot } from './api';

function ok(cond: boolean, what: string): void {
	if (!cond) throw new Error(`FAIL: ${what}`);
}

const snap = (over: Partial<ImportSnapshot>): ImportSnapshot => ({
	phase: 'matching', total: 400, done: 120, matched: 110, check: 6, missing: 4,
	lists: [], recent: [], step: [0, 0], results: [], ...over
});

ok(importBar(null) === null, 'no import, no bar');
ok(importBar(snap({}))?.line === 'matching' && importBar(snap({}))?.percent === 30, 'how far the matching is');
ok(importBar(snap({ total: 0, done: 0 }))?.line === 'starting', 'no "0 of 0" while the playlists are read');
ok(importBar(snap({ waitingUntil: 1760000000 }))?.line === 'waiting', 'a rest says so');
ok(importBar(snap({ phase: 'review' }))?.line === 'review', 'an import that waits for you keeps its bar');
ok(importBar(snap({ phase: 'creating', step: [1, 4] }))?.percent === 25, 'creating counts its steps');
for (const phase of ['done', 'failed', 'cancelled'] as const)
	ok(importBar(snap({ phase })) === null, `${phase}: the bar goes away`);
ok(importBar(snap({ update: 'VLPL1' })) === null, 'an update has no dialog to open');
console.log('ok');
