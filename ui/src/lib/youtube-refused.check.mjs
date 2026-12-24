// Self-check for what the listener sees when YouTube refuses: the two messages from the core pass
// the app's error wording untouched, and the "Sign in" button is offered only when it helps. Reads
// the real orchestrator.rs and runs the real handler from player.svelte.ts with stubs:
//
//     node --experimental-strip-types ui/src/lib/youtube-refused.check.mjs
import { readFileSync } from 'node:fs';
import { stripTypeScriptTypes } from 'node:module';

const { looksFriendly, friendlyError } = await import('./neterr.ts');

const read = (p) => readFileSync(new URL(p, import.meta.url), 'utf8');
function ok(cond, what) {
	if (!cond) throw new Error(`FAIL: ${what}`);
}

const core = read('../../../crates/core/src/orchestrator.rs');
const signIn = core.match(/#\[error\("([^"]*)"\)\]\s*SignInRequired\(String\)/)?.[1];
const refused = core.match(/pub const REFUSED_MESSAGE: &str =\s*"([^"]*)";/)?.[1];
ok(signIn && refused, 'orchestrator.rs still holds both messages');

// C4: short, friendly, and shown as written.
for (const text of [signIn, refused]) {
	ok(!text.includes('{'), `C4 nothing is filled into the text: ${text}`);
	ok(text.length <= 140, `C4 at most 140: ${text.length} ${text}`);
	ok(looksFriendly(text), `C4 looksFriendly: ${text}`);
	ok(friendlyError(text) === text, `C4 friendlyError keeps it: ${text}`);
	ok(friendlyError(text, "Couldn't play this song") === text, `C4 with a context too: ${text}`);
	ok(!/\b(bots?|robot|captcha|block(ed|ing)?|banned|flagged)\b/i.test(text), `C4 claims nothing: ${text}`);
}

// C5: the playback error handler.
const player = read('./player.svelte.ts');
const handler = player.match(/api\.onPlaybackError\(([\s\S]*?)\),\n\t\tapi\.onPlaybackNotice/)?.[1];
ok(handler, 'player.svelte.ts still handles playback errors');
function show(msg, account) {
	const toasts = [];
	let signIns = 0;
	const scope = {
		playback: { now: { loading: true } },
		auth: { account },
		kitToast: { fail: (...a) => toasts.push(a) },
		startSignIn: () => signIns++
	};
	const fn = new Function(...Object.keys(scope), `return (${stripTypeScriptTypes(handler)});`)(
		...Object.values(scope)
	);
	fn(msg);
	ok(toasts.length === 1, `one toast for ${msg}`);
	const [text, title, opts] = toasts[0];
	ok(text === msg && title === "Couldn't play this song", `the message is shown as sent: ${text}`);
	ok(scope.playback.now.loading === false, 'the spinner stops');
	const action = opts.action;
	if (action) {
		ok(action.label === 'Sign in', `label: ${action.label}`);
		ok(signIns === 0, 'nothing signs in before the press');
		action.onClick();
		ok(signIns === 1, 'the press starts sign-in');
	}
	return !!action;
}

const signedOut = [null, undefined, { signedIn: false }];
for (const account of signedOut) ok(show(signIn, account), `C5 offered when signed out: ${JSON.stringify(account)}`);
ok(!show(signIn, { signedIn: true }), 'C5 never when signed in');

// Every other sentence the core can send as a playback error.
const enumBody = core.match(/pub enum ResolveError \{([\s\S]*?)\n\}/)[1];
const others = [...enumBody.matchAll(/#\[error\("([^"]*)"\)\]\s*(\w+)/g)]
	.filter(([, , name]) => name !== 'SignInRequired')
	.map(([, text]) => text.replace('{REFUSED_MESSAGE}', refused).replace('{0}', 'dQw4w9WgXcQ'));
ok(others.length >= 5, `found the other errors: ${others.length}`);
for (const text of [...others, "Can't play this file.", 'YouTube wants you to sign in before it lets you download more.'])
	for (const account of [...signedOut, { signedIn: true }])
		ok(!show(text, account), `C5 never for another error: ${text}`);

console.log('ok');
