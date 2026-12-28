// How long an open search that only the library could answer waits before it asks YouTube again.
// Ever more rarely: one search is a burst of requests, and YouTube's bot check lasts longer the more
// it gets. But never longer than a minute: up to 5 minutes read as "search is broken". A new search
// asks at once and starts from the first wait. The phones wait the same (`SearchWait` there).
export const FIRST_WAIT = 5_000;
export const LONGEST_WAIT = 60_000;
/** The wait after `ms`; 0 = it was asked at once. */
export const nextWait = (ms: number) => (ms ? Math.min(ms * 2, LONGEST_WAIT) : FIRST_WAIT);
