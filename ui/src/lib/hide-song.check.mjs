// Self-check for "Hide song" in the track menu: wherever the menu was opened, hiding has to reach
// the core as "hidden everywhere", the only hiding that playback and the greyed rows know
// (`polish/explicit.rs`), and the menu then has to offer the way back. It runs the real source of
// definitions.ts and library.svelte.ts with their imports stubbed:
//
//     node ui/src/lib/hide-song.check.mjs
import { readFileSync } from 'node:fs';
import { stripTypeScriptTypes } from 'node:module';

function ok(cond, what) {
	if (!cond) throw new Error(`FAIL: ${what}`);
}

/** A stand-in for any import this check has no interest in. */
const any = () =>
	new Proxy(function () {}, {
		get: (_, k) => (k === Symbol.toPrimitive || k === 'then' ? undefined : any()),
		apply: () => any(),
		construct: () => any()
	});

/** Run a TypeScript module with `stubs` in place of its imports; answers the named bindings. */
function load(path, stubs, wanted) {
	const names = new Set();
	const js = stripTypeScriptTypes(readFileSync(new URL(path, import.meta.url), 'utf8'))
		.replace(/^import\s+([\s\S]*?)\s+from\s+['"][^'"]+['"];?/gm, (_, clause) => {
			for (const word of clause.match(/\w+/g)) if (word !== 'as' && word !== 'type') names.add(word);
			return '';
		})
		.replace(/^export\s+/gm, '');
	const keys = [...new Set([...names, ...Object.keys(stubs)])];
	return new Function(...keys, `${js}\nreturn { ${wanted.join(', ')} };`)(
		...keys.map((k) => (k in stubs ? stubs[k] : any()))
	);
}

// The core's `hidden_songs` table: one row per song and context, '' = everywhere.
const table = new Set();
const key = (videoId, contextId) => `${videoId}|${contextId ?? ''}`;
/** What `hidden_ids` and `hidden_everywhere` read: the songs playback steps over. */
const skipped = (videoId) => table.has(key(videoId));
const api = {
	libHideSong: async (videoId, _song, contextId) => {
		const added = !table.has(key(videoId, contextId));
		table.add(key(videoId, contextId));
		return added;
	},
	libUnhideSong: async (videoId, contextId) => {
		table.delete(key(videoId, contextId));
		return null;
	},
	isLocalId: () => false
};
const rune = Object.assign((v) => v, { by: (f) => f(), raw: (v) => v, snapshot: (v) => v });
const { lib } = load(
	'./library.svelte.ts',
	{ api, $state: rune, $derived: rune, SvelteSet: Set, SvelteMap: Map },
	['lib']
);
let undo;
const { trackMenu } = load(
	'./kit/menus/definitions.ts',
	{
		api,
		lib,
		A: new Proxy(
			{ isOwnPlaylist: () => false, songArtists: () => [] },
			{ get: (t, k) => t[k] ?? any() }
		),
		toast: () => {},
		toastUndo: (_text, f) => (undo = f)
	},
	['trackMenu']
);

const song = { video_id: 'abc', title: 'A song', artists: 'Someone' };
const hideItem = (ctx) => trackMenu([song], ctx).find((e) => /hide song/i.test(e.label ?? ''));
const playlist = { playlistId: 'VLPLsomeone', own: false };

for (const [where, ctx] of [['a search result', {}], ["someone else's playlist", playlist]]) {
	table.clear();
	lib.hidden.clear();
	ok(hideItem(ctx).label === 'Hide song', `${where}: offers Hide song`);
	await hideItem(ctx).onSelect();
	ok(skipped('abc'), `${where}: playback steps over the song after Hide song`);
	ok(hideItem(ctx).label === 'Unhide song', `${where}: then offers Unhide song`);
	await undo();
	ok(!skipped('abc') && hideItem(ctx).label === 'Hide song', `${where}: Undo brings it back`);
}

// Hidden in one place, unhidden in the other.
await hideItem({}).onSelect();
await hideItem(playlist).onSelect();
ok(!skipped('abc'), 'hidden from a search result, unhidden in a playlist');

console.log('ok');
