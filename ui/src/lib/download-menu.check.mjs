// Self-check for the "Download" item of the playlist menus, the playlist page's Download button and
// what the button shows after a press on an empty playlist. It runs the real source of
// definitions.ts, the page's expressions and downloads.svelte.ts with their imports stubbed:
//
//     node ui/src/lib/download-menu.check.mjs
import { readFileSync } from 'node:fs';
import { stripTypeScriptTypes } from 'node:module';

const read = (p) => readFileSync(new URL(p, import.meta.url), 'utf8');
function ok(cond, what) {
	if (!cond) throw new Error(`FAIL: ${what}`);
}

/** A stand-in for any import this check has no interest in. */
const any = () =>
	new Proxy(function () {}, {
		get: (_, k) => (k === Symbol.toPrimitive || k === 'then' ? undefined : any()),
		apply: () => any()
	});

/** Run a TypeScript module with `stubs` in place of its imports; answers the named bindings. */
function load(path, stubs, wanted) {
	let js = stripTypeScriptTypes(read(path), { mode: 'transform' });
	const names = new Set();
	js = js.replace(/^import\s+([\s\S]*?)\s+from\s+['"][^'"]+['"];?/gm, (_, clause) => {
		const star = clause.match(/\*\s+as\s+(\w+)/);
		if (star) names.add(star[1]);
		const braces = clause.match(/\{([\s\S]*)\}/);
		for (const part of braces ? braces[1].split(',') : [])
			if (part.trim()) names.add(part.trim().split(/\s+as\s+/).pop());
		const def = clause.match(/^\s*(\w+)\s*(,|$)/);
		if (def) names.add(def[1]);
		return '';
	});
	js = js.replace(/^export\s+/gm, '');
	const keys = [...new Set([...names, ...Object.keys(stubs)])];
	const make = new Function(...keys, `${js}\nreturn { ${wanted.join(', ')} };`);
	return make(...keys.map((k) => (k in stubs ? stubs[k] : any())));
}

// The real id rules of api.ts.
const apiSource = read('./api.ts');
const constant = (name) => {
	const m = apiSource.match(new RegExp(`export const ${name} = '([^']*)'`));
	ok(m, `api.ts still defines ${name}`);
	return m[1];
};
const api = {
	ON_REPEAT_ID: constant('ON_REPEAT_ID'),
	LIKED_ID: constant('LIKED_ID'),
	LIKED_MUSIC_ID: constant('LIKED_MUSIC_ID'),
	LOCAL_SONG_PREFIX: constant('LOCAL_SONG_PREFIX'),
	LOCAL_ALBUM_PREFIX: constant('LOCAL_ALBUM_PREFIX'),
	LOCAL_ARTIST_PREFIX: constant('LOCAL_ARTIST_PREFIX'),
	LOCAL_PLAYLIST_PREFIX: constant('LOCAL_PLAYLIST_PREFIX')
};
for (const name of ['isLocalPlaylist', 'isLocalId']) {
	const m = apiSource.match(new RegExp(`export const ${name} = ([\\s\\S]*?);\\n`));
	ok(m, `api.ts still defines ${name}`);
	const fn = stripTypeScriptTypes(`const f = ${m[1]};`);
	api[name] = new Function(...Object.keys(api), `${fn}\nreturn f;`)(...Object.values(api));
}

// Seeded, so a failure repeats.
let seed = 20261223;
const rnd = (n) => {
	seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0;
	return Math.floor((seed / 4294967296) * n);
};
const chars = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_-';
const word = (n) => Array.from({ length: n }, () => chars[rnd(chars.length)]).join('');

const downloaded = new Set();
const owned = new Set();
const actions = new Proxy(
	{ isOwnPlaylist: (id) => api.isLocalPlaylist(id) || owned.has(id) },
	{ get: (t, k) => t[k] ?? any() }
);
const menus = load(
	'./kit/menus/definitions.ts',
	{
		api,
		A: actions,
		isCollectionDownloaded: (id) => downloaded.has(id),
		lib: { folders: [], folderOf: () => undefined, isSaved: () => false }
	},
	['playlistMenu', 'albumMenu', 'itemMenu']
);
const downloadLabels = (entries) =>
	entries.map((e) => e.label).filter((l) => l === 'Download' || l === 'Remove download');

function menusOf(item) {
	const out = [menus.itemMenu(item, {}), menus.itemMenu(item, { sidebar: true })];
	if (item.kind === 'playlist') out.push(menus.playlistMenu(item));
	if (item.kind === 'album') out.push(menus.albumMenu(item));
	return out;
}

// ── A1 ──
const failures = [];
function test(name, fn) {
	try {
		fn();
		console.log(`ok   ${name}`);
	} catch (e) {
		failures.push(name);
		console.error(`FAIL ${name}: ${e.message}`);
	}
}

function expectEntry(id, isOwned) {
	for (const isDown of [false, true]) {
		downloaded.clear();
		owned.clear();
		if (isDown) downloaded.add(id);
		if (isOwned) owned.add(id);
		const want = isDown ? 'Remove download' : 'Download';
		for (const menu of menusOf({ kind: 'playlist', id, title: word(8) })) {
			const got = downloadLabels(menu);
			ok(got.length === 1 && got[0] === want, `${id} downloaded=${isDown}: got [${got}], want ${want}`);
		}
	}
}

test('A1 every playlist the person made has the download item', () => {
	for (const n of [0, 1, 2, 9, 10, 999999]) expectEntry(`LOCALPLAYLIST:${n}`, true);
	for (let i = 0; i < 300; i++) expectEntry(`LOCALPLAYLIST:${rnd(1e9)}`, true);
});

test('A1 every YouTube playlist has the download item, own or not', () => {
	expectEntry(api.LIKED_ID, true);
	for (let i = 0; i < 300; i++)
		expectEntry(`${['VLPL', 'PL', 'VLRDCLAK5uy_', 'RDAMPL'][rnd(4)]}${word(1 + rnd(32))}`, rnd(2) === 0);
});

// ── A2 ──
test('A2 files on disk never have the download item', () => {
	for (let i = 0; i < 300; i++) {
		const [prefix, kind] = [
			[api.LOCAL_SONG_PREFIX, 'playlist'],
			[api.LOCAL_ALBUM_PREFIX, 'album'],
			[api.LOCAL_ALBUM_PREFIX, 'playlist'],
			[api.LOCAL_ARTIST_PREFIX, 'artist'],
			[api.LOCAL_ARTIST_PREFIX, 'playlist']
		][i % 5];
		// Half the time the key itself looks like a playlist id.
		const id = prefix + (rnd(2) ? `LOCALPLAYLIST:${rnd(50)}` : word(1 + rnd(20)));
		downloaded.clear();
		if (rnd(2)) downloaded.add(id);
		for (const menu of menusOf({ kind, id, title: word(6) })) {
			const got = downloadLabels(menu);
			ok(got.length === 0, `${kind} ${id}: got [${got}]`);
		}
	}
});

test('A2 On Repeat never has the download item', () => {
	for (const isDown of [false, true]) {
		downloaded.clear();
		if (isDown) downloaded.add(api.ON_REPEAT_ID);
		for (const menu of menusOf({ kind: 'playlist', id: api.ON_REPEAT_ID, title: 'On Repeat' }))
			ok(downloadLabels(menu).length === 0, `On Repeat downloaded=${isDown}`);
	}
});

// ── A3: the page's button ──
const page = read('../routes/playlist/[id]/+page.svelte');
const targetExpr = page.match(/const downloadTarget = \$derived<[^(]*>\(([\s\S]*?)\n\t\);/);
const buttonProp = page.match(/<ActionBar[\s\S]*?\n\t\tdownload=\{(.*)\}\n/);
/** What the page hands ActionBar as `download`, which draws the button exactly when it is set. */
function pageDownload(id, rows) {
	ok(targetExpr && buttonProp, 'the page still has downloadTarget and ActionBar download=');
	const scope = {
		id,
		api,
		rows,
		isLiked: id === api.LIKED_ID,
		title: 'Mine',
		item: { subtitle: null },
		pl: { cover: null, thumbnail: null, items: rows }
	};
	const f = new Function(
		...Object.keys(scope),
		`const downloadTarget = (${targetExpr[1]});\nreturn (${buttonProp[1]});`
	);
	return f(...Object.values(scope));
}

test('A3 the page has the button for a playlist the person made, with songs and with none', () => {
	for (let i = 0; i < 50; i++) {
		const id = `LOCALPLAYLIST:${rnd(1e6)}`;
		for (const n of [0, 1, 1 + rnd(30)]) {
			const t = pageDownload(id, Array.from({ length: n }, () => ({ video_id: word(11) })));
			ok(t && t.id === id && t.kind === 'playlist', `${id} with ${n} songs: ${JSON.stringify(t)}`);
		}
	}
});

test('A3 the page has no button on On Repeat', () => {
	ok(pageDownload(api.ON_REPEAT_ID, []) === undefined, 'empty On Repeat');
	ok(pageDownload(api.ON_REPEAT_ID, [{ video_id: 'a' }]) === undefined, 'full On Repeat');
});

// ── A3: a press on an empty playlist ──
// The backend answers an empty list with a collection of total 0, done 0, failed 0 (store::statuses
// counts the members).
async function pressOnEmpty() {
	let changed;
	const summary = (cols) => ({ count: 0, bytes: 0, queued: 0, failed: 0, added: [], removed: [], collections: cols });
	const $state = (v) => v;
	$state.snapshot = (v) => v;
	const d = load(
		'./downloads.svelte.ts',
		{
			$state,
			SvelteMap: Map,
			SvelteSet: Set,
			api: {
				onDownloadsChanged: async (f) => (changed = f),
				onDownloadsProgress: async () => {},
				onDownloadsNetwork: async () => {},
				downloadsSnapshot: async () => {
					throw new Error('none');
				},
				downloadsAdd: async (c) =>
					changed(summary([{ ...c, total: 0, done: 0, failed: 0, bytes: 0, addedAt: 1 }])),
				downloadsRemove: async () => changed(summary([]))
			},
			setArtResolver: () => {},
			setTimeout: () => 0,
			clearTimeout: () => {}
		},
		['initDownloads', 'toggleDownload', 'collectionState', 'isCollectionDownloaded']
	);
	await d.initDownloads();
	const id = 'LOCALPLAYLIST:7';
	const target = { id, kind: 'playlist', title: 'Empty', subtitle: null, thumbnail: null };
	await d.toggleDownload(target);
	const after = d.collectionState(id).state;
	// Songs are added and the backend's sync downloads them.
	changed(summary([{ ...target, total: 2, done: 2, failed: 0, bytes: 10, addedAt: 1 }]));
	const filled = d.collectionState(id).state;
	await d.toggleDownload(target);
	return { after, filled, removed: d.collectionState(id).state };
}

const press = await pressOnEmpty();
test('A3 a press on an empty playlist does not leave it downloading or marked downloaded', () => {
	ok(!['waiting', 'downloading'].includes(press.after), `the button stays "${press.after}" (spinning ring) with nothing to download`);
	ok(press.after !== 'done', 'an empty playlist reads as downloaded');
});
test('A3 the mark follows the songs added afterwards and can be removed', () => {
	ok(press.filled === 'done', `after the songs arrive: ${press.filled}`);
	ok(press.removed === 'none', `after removing: ${press.removed}`);
});

if (failures.length) throw new Error(`${failures.length} rule check(s) failed`);
console.log('ok');
