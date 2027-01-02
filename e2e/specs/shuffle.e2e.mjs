// Shuffle plays the whole playlist (fjenn/spotless#7), on the INSTALLED app (Windows / Linux).
// A playlist of ten local files is played the way a user does it: the page's Shuffle button, a
// double-click on a row, Next. What the queue holds is read back from the app itself.
// Run it alone: E2E_SPEC=./specs/shuffle.e2e.mjs. On 1.0.5 the tests marked [#7] fail.
import os from 'node:os';
import path from 'node:path';
import assert from 'node:assert/strict';
import * as sys from '../lib/os.mjs';

const OUT = path.resolve(process.env.E2E_OUT || 'out');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const DIR = path.join(os.tmpdir(), 'spotless e2e shuffle');
const NAMES = Array.from({ length: 10 }, (_, i) => `Song ${String(i + 1).padStart(2, '0')}`);
let id; // the playlist
let other; // a second playlist
let n = 0;

async function inv(cmd, args = {}) {
	const r = await browser.executeAsync(
		(c, a, done) => {
			window.__TAURI_INTERNALS__.invoke(c, a).then(
				(ok) => done({ ok: ok === undefined ? null : ok }),
				(err) => done({ err: String(err && err.message ? err.message : err) })
			);
		},
		cmd,
		args
	);
	if (r && 'err' in r) throw new Error(`${cmd}: ${r.err}`);
	return r?.ok;
}
async function until(fn, { timeout = 30_000, every = 300, msg = 'condition' } = {}) {
	const end = Date.now() + timeout;
	let last;
	while (Date.now() < end) {
		try {
			last = await fn();
			if (last) return last;
		} catch (e) {
			last = e;
		}
		await sleep(every);
	}
	throw new Error(`timed out waiting for ${msg}${last instanceof Error ? `: ${last.message}` : ''}`);
}
async function shot(name) {
	n += 1;
	await browser.saveScreenshot(path.join(OUT, 'shots', `s${String(n).padStart(2, '0')}-${name}.png`)).catch(() => {});
}
async function toMain() {
	for (const h of await browser.getWindowHandles()) {
		await browser.switchToWindow(h);
		const ok = await browser
			.execute(() => window.__TAURI_INTERNALS__?.metadata?.currentWebview?.label === 'main')
			.catch(() => false);
		if (ok) return true;
	}
	return false;
}
async function go(href) {
	await browser.execute((h) => {
		const a = document.createElement('a');
		a.href = h;
		document.body.appendChild(a);
		a.click();
		a.remove();
	}, href);
	await until(async () => decodeURIComponent(await browser.execute(() => location.pathname)) === href, { msg: `page ${href}` });
	await $('[data-track-row]').waitForDisplayed({ timeout: 20_000 });
	await sleep(800);
}
const row = (text) => $(`//*[@data-track-row][contains(normalize-space(.), "${text}")]`);
/** The page's own Shuffle button, and the player bar's. */
const PAGE = 'main button[aria-label="Enable shuffle"]';
const BAR = '[aria-label="Now playing bar"] button[aria-label*="huffle"]';
const press = async (sel) => {
	const b = await $(sel);
	await b.waitForDisplayed({ timeout: 20_000 });
	await b.click();
	await sleep(500);
};

const queue = () => inv('get_queue');
const own = (q) => q.items.filter((s) => NAMES.includes(s.title)).map((s) => s.title);
const now = (q) => q.items[q.currentIndex]?.title;
/** Playlist songs that can still come up. */
const ahead = (q) => q.items.slice(q.currentIndex + 1).map((s) => s.title).filter((t) => NAMES.includes(t));
const others = (title) => NAMES.filter((t) => t !== title);
const same = (a, b, msg) => assert.deepEqual([...a].sort(), [...b].sort(), msg);

async function dblRow(title) {
	const r = await row(title);
	await browser.execute((x) => x.scrollIntoView({ block: 'center' }), r);
	await sleep(500);
	const here = decodeURIComponent(await browser.execute(() => location.pathname)).split('/').pop();
	const started = async () => {
		const q = await queue();
		return now(q) === title && q.sourceId === here;
	};
	await r.doubleClick().catch(() => {});
	// Missed (a tooltip or toast over the row): the page's own double-click handler.
	if (!(await until(started, { timeout: 5000 }).catch(() => false))) {
		await browser.execute((x) => x.dispatchEvent(new MouseEvent('dblclick', { bubbles: true, cancelable: true, detail: 2 })), await row(title));
	}
	await until(started, { msg: `${title} playing` });
	await sleep(600);
	return queue();
}
/** The switch on the settings page: the pages' Shuffle buttons go by it too, so not past it with `inv`. */
async function keepShuffle(on) {
	await browser.execute(() => {
		const a = document.createElement('a');
		a.href = '/settings';
		document.body.appendChild(a);
		a.click();
		a.remove();
	});
	const sw = await $('[role="switch"][aria-label="Keep shuffle on across queues"]');
	await sw.waitForExist({ timeout: 20_000 });
	if ((await sw.getAttribute('aria-checked')) !== String(on)) await browser.execute((x) => x.click(), sw);
	await until(async () => ((await inv('get_settings')).sticky_shuffle !== 'false') === on, { msg: `switch ${on}` });
}
/** Nothing shuffled, nothing armed: the state every test starts from. */
async function reset() {
	if ((await inv('smart_shuffle_state'))?.on) await inv('smart_shuffle_set', { on: false });
	if ((await queue()).shuffle) await inv('toggle_shuffle');
	if (!decodeURIComponent(await browser.execute(() => location.pathname)).endsWith(id)) await go(`/playlist/${id}`);
}

describe('Shuffle', () => {
	before(async () => {
		await until(async () => (await browser.getWindowHandles()).length > 0 && (await toMain()), { timeout: 90_000, msg: 'main window' });
		await $('[aria-label="Now playing bar"]').waitForDisplayed({ timeout: 60_000 });
		for (let i = 0; i < 6; i++) {
			const b = await $('//button[normalize-space(.)="Not now"]');
			if (!(await b.isDisplayed().catch(() => false))) {
				await sleep(700);
				continue;
			}
			await browser.execute((x) => x.click(), b); // a dialog sliding in covers it for a moment
			await sleep(700);
		}
		NAMES.forEach((t, i) => sys.writeWav(path.join(DIR, `E2E Band - ${t}.wav`), 60, 300 + i * 40));
		await inv('add_local_folder', { path: DIR });
		const songs = await until(async () => {
			const s = (await inv('get_local_library')).songs.filter((x) => NAMES.includes(x.title));
			return s.length === NAMES.length ? s.sort((a, b) => a.title.localeCompare(b.title)) : null;
		}, { msg: 'ten local songs' });
		id = await inv('create_playlist', { title: 'E2E mix', local: true });
		await inv('add_to_local_playlist', { playlistId: id, items: songs });
		other = await inv('create_playlist', { title: 'E2E other', local: true });
		await inv('add_to_local_playlist', { playlistId: other, items: songs.slice(0, 4) });
	});

	it('[#7] Shuffle armed, then a row: shuffled, and the songs above it can come up', async () => {
		await go(`/playlist/${id}`);
		await press(PAGE);
		// Armed, nothing playing yet: the button offers the next mode, and no song has started.
		await $(PAGE).waitForExist({ reverse: true, timeout: 5000 });
		assert.notEqual((await queue()).sourceId, id, 'the playlist has not started');
		const q = await dblRow('Song 05');
		await shot('armed-row');
		assert.equal(q.shuffle, true, 'shuffle is on');
		same(ahead(q), others('Song 05'), 'all nine other songs are up next');
	});

	it('[#7] another row of the shuffled playlist: shuffle stays on, every song in the mix', async () => {
		await reset();
		await go(`/playlist/${id}`);
		await dblRow('Song 01');
		await press(BAR);
		await until(async () => (await queue()).shuffle, { msg: 'shuffle on' });
		const q = await dblRow('Song 08');
		assert.equal(q.shuffle, true, 'shuffle stayed on');
		same(ahead(q), others('Song 08'), 'all nine other songs are up next');
	});

	it('[#7] Shuffle turned on mid-playlist: the songs above the playing one join the mix', async () => {
		await reset();
		const q0 = await dblRow('Song 06');
		assert.equal(q0.shuffle, false, 'starts in order');
		assert.deepEqual(ahead(q0), NAMES.slice(6), 'in order: 7-10 are next');
		await press(BAR);
		const q = await until(async () => {
			const x = await queue();
			return x.shuffle ? x : null;
		}, { msg: 'shuffle on' });
		await shot('mid-playlist');
		assert.equal(now(q), 'Song 06', 'the playing song plays on');
		same(ahead(q), others('Song 06'), 'all nine other songs are up next');
	});

	it('[#7] listening on with Next: all ten songs really play, none twice', async () => {
		await reset();
		await dblRow('Song 06');
		await press(BAR);
		await until(async () => (await queue()).shuffle, { msg: 'shuffle on' });
		const heard = [now(await queue())];
		for (let i = 0; i < 9; i++) {
			await $('[aria-label="Next"]').click();
			const t = await until(async () => {
				const p = await inv('get_playback');
				return p.now && !p.now.loading && !p.paused && p.position > 0.3 && p.now.title !== heard.at(-1) ? p.now.title : null;
			}, { msg: `song ${i + 2} sounding after ${heard.at(-1)}` });
			heard.push(t);
		}
		console.log('heard:', heard.join(', '));
		same(heard, NAMES, 'every song of the playlist played once');
	});

	it('shuffle off again: the playlist order is back, the song plays on', async () => {
		await reset();
		await dblRow('Song 06');
		await inv('toggle_shuffle');
		assert.equal((await queue()).shuffle, true);
		await inv('toggle_shuffle');
		const q = await queue();
		assert.equal(q.shuffle, false);
		assert.equal(now(q), 'Song 06');
		assert.deepEqual(own(q), NAMES, 'the playlist order');
		assert.deepEqual(ahead(q), NAMES.slice(6));
	});

	it('shuffle off: a row plays the playlist in order', async () => {
		await reset();
		const q = await dblRow('Song 03');
		assert.equal(q.shuffle, false);
		assert.deepEqual(own(q), NAMES);
		assert.deepEqual(ahead(q), NAMES.slice(3));
	});

	it('another playlist opened while one plays shuffled is shuffled too, until shuffle is turned off', async () => {
		await reset();
		await dblRow('Song 02');
		await inv('toggle_shuffle');
		await go(`/playlist/${other}`);
		const q = await dblRow('Song 03');
		assert.equal(q.shuffle, true);
		same(ahead(q), ['Song 01', 'Song 02', 'Song 04'], 'the other three songs are up next');
		await inv('toggle_shuffle');
		await go(`/playlist/${id}`);
		assert.equal((await dblRow('Song 03')).shuffle, false);
	});

	it('"Keep shuffle on across queues" off: another playlist starts in order', async () => {
		await reset();
		await keepShuffle(false);
		await go(`/playlist/${id}`);
		await dblRow('Song 02');
		await inv('toggle_shuffle');
		await go(`/playlist/${other}`);
		const q = await dblRow('Song 03');
		await keepShuffle(true);
		assert.equal(q.shuffle, false);
		assert.deepEqual(ahead(q), NAMES.slice(3, 4));
	});
});
