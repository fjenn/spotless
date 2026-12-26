import type { SkipReason } from './api';

/**
 * `reasons` with the `offline` ones left out while the app is online. A page asks why rows are
 * skipped when it loads; an answer given offline would otherwise keep its songs greyed, and its
 * Play button dead, after the network is back.
 */
export function liveReasons(
	reasons: Record<string, SkipReason>,
	offline: boolean
): Record<string, SkipReason> {
	if (offline || !Object.values(reasons).includes('offline')) return reasons;
	return Object.fromEntries(Object.entries(reasons).filter(([, r]) => r !== 'offline'));
}
