// Focus requests for the top-bar search field (⌘K / ⌘⇧L / menu://search).
export const searchFocus = $state({ seq: 0 });
export const focusSearch = () => searchFocus.seq++;

/** Enter on the words the results page already shows: it asks again at once if YouTube hadn't answered. */
export const searchAgain = $state({ seq: 0 });
