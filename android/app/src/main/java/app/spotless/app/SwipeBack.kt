// iOS: re-enables the interactive edge swipe on navigation stacks whose bar is hidden
// (`UINavigationController` as its own gesture delegate). Android needs nothing here: Back is the
// system's (button, edge gesture, predictive back), and the Shell agent's `BackHandler` pops the
// current tab's stack with `Router.pop()` (closing overlays first with `Router.dismissOverlays()`).
package app.spotless.app
