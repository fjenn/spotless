// What the bar at the foot of Your Library says about a Spotify import (import/ImportBar.svelte).
// Pure, so `importbar.check.ts` can run it under plain node.
import type { ImportSnapshot } from './api';

export interface ImportBarState {
	/** Which `import.pill_…` line it shows. */
	line: 'starting' | 'matching' | 'waiting' | 'review' | 'creating';
	percent: number;
}

/** Nothing to show without an import, once it ended (the toasts in import.svelte.ts say how), and
 *  for an "Update from Spotify", which never takes the dialog. */
export function importBar(s: ImportSnapshot | null): ImportBarState | null {
	if (!s || s.update) return null;
	const pct = (done: number, total: number) => (total ? Math.round((done / total) * 100) : 0);
	switch (s.phase) {
		case 'matching':
			// No songs yet: a profile's playlists are still being read.
			return { line: !s.total ? 'starting' : s.waitingUntil ? 'waiting' : 'matching', percent: pct(s.done, s.total) };
		case 'review':
			return { line: 'review', percent: 100 };
		case 'creating':
			return { line: 'creating', percent: pct(s.step[0], s.step[1]) };
		default:
			return null;
	}
}
