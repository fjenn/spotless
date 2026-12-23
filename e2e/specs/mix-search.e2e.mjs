// Two things a listener met on 1.0.6, on the INSTALLED app (Windows / Linux):
//   - a song picked in a shuffled Your Mix keeps the rest of the mix shuffled (#9);
//   - a search YouTube doesn't answer, on a working network, says so instead of "You're offline" (#10).
// Run it alone: E2E_SPEC=./specs/mix-search.e2e.mjs. The mix is made the way the app makes one,
// from listening history: ten local songs with plays written to the app's database.
import { spawnSync } from 'node:child_process';
import dns from 'node:dns/promises';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import assert from 'node:assert/strict';
import { DatabaseSync } from 'node:sqlite';
import * as sys from '../lib/os.mjs';

const OUT = path.resolve(process.env.E2E_OUT || 'out');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const DIR = path.join(os.tmpdir(), 'spotless e2e mix');
const WORDS = ['Amber', 'Birch', 'Cobalt', 'Dune', 'Ember', 'Fjord', 'Grove', 'Harbor', 'Island', 'Juniper'];
const DATA = path.join(sys.IS_WIN ? process.env.APPDATA : path.join(os.homedir(), '.local', 'share'), 'app.spotless.desktop');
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
	await browser.saveScreenshot(path.join(OUT, 'shots', `m${String(n).padStart(2, '0')}-${name}.png`)).catch(() => {});
}
async function toMain() {
	for (const h of await browser.getWindowHandles()) {
		await browser.switchToWindow(h);
		if (await browser.execute(() => window.__TAURI_INTERNALS__?.metadata?.currentWebview?.label === 'main').catch(() => false)) return true;
	}
	return false;
}
const link = (href) =>
	browser.execute((h) => {
		const a = document.createElement('a');
		a.href = h;
		document.body.appendChild(a);
		a.click();
		a.remove();
	}, href);
const row = (text) => $(`//*[@data-track-row][contains(normalize-space(.), "${text}")]`);
const queue = () => inv('get_queue');
const now = (q) => q.items[q.currentIndex]?.title;
const ahead = (q) => q.items.slice(q.currentIndex + 1).map((s) => s.title).filter((t) => WORDS.includes(t));
async function pick(title) {
	const r = await row(title);
	await browser.execute((x) => x.scrollIntoView({ block: 'center' }), r);
	await sleep(500);
	const on = async () => now(await queue()) === title;
	await r.doubleClick().catch(() => {});
	if (!(await until(on, { timeout: 5000 }).catch(() => false)))
		await browser.execute((x) => x.dispatchEvent(new MouseEvent('dblclick', { bubbles: true, cancelable: true, detail: 2 })), await row(title));
	await until(on, { msg: `${title} playing` });
	await sleep(600);
	return queue();
}
async function type(q) {
	const box = await $('[aria-label="Songs, artists or podcasts"]');
	await box.click();
	await box.setValue(q);
}
const main = () => browser.execute(() => document.querySelector('main')?.innerText ?? '');

// ── YouTube cut off for the app, the rest of the network left alone ─────────────────────────────
const HOSTS = ['music.youtube.com', 'www.youtube.com', 'youtube.com', 'youtubei.googleapis.com', 'm.youtube.com'];
const run = (cmd, args) => {
	const r = spawnSync(cmd, args, { encoding: 'utf8' });
	if (r.status !== 0) throw new Error(`${cmd} ${args.join(' ')}: ${r.stderr || r.stdout}`);
};
let undo = [];
async function cutYouTube() {
	if (sys.IS_WIN) {
		run('powershell.exe', ['-NoProfile', '-Command', `New-NetFirewallRule -DisplayName e2e-cut -Direction Outbound -Program '${process.env.SPOTLESS_APP}' -Action Block | Out-Null`]);
		undo.push(() => run('powershell.exe', ['-NoProfile', '-Command', 'Remove-NetFirewallRule -DisplayName e2e-cut']));
		return;
	}
	const ips = new Set();
	for (const h of HOSTS) for (const ip of await dns.resolve4(h).catch(() => [])) ips.add(ip);
	fs.copyFileSync('/etc/hosts', path.join(os.tmpdir(), 'hosts.e2e'));
	run('sudo', ['sh', '-c', `echo '127.0.0.1 ${HOSTS.join(' ')}' >> /etc/hosts`]);
	undo.push(() => run('sudo', ['cp', path.join(os.tmpdir(), 'hosts.e2e'), '/etc/hosts']));
	for (const ip of ips) {
		const rule = ['-d', ip, '-p', 'tcp', '--dport', '443', '-j', 'REJECT', '--reject-with', 'tcp-reset'];
		run('sudo', ['iptables', '-I', 'OUTPUT', ...rule]);
		undo.push(() => run('sudo', ['iptables', '-D', 'OUTPUT', ...rule]));
	}
}
function restore() {
	for (const u of undo.splice(0)) u();
}

describe('Your Mix and search', () => {
	before(async () => {
		await until(async () => (await browser.getWindowHandles()).length > 0 && (await toMain()), { timeout: 90_000, msg: 'main window' });
		await $('[aria-label="Now playing bar"]').waitForDisplayed({ timeout: 60_000 });
		for (let i = 0; i < 6; i++) {
			const b = await $('//button[normalize-space(.)="Not now"]');
			if (await b.isDisplayed().catch(() => false)) await browser.execute((x) => x.click(), b);
			await sleep(700);
		}
		WORDS.forEach((t, i) => sys.writeWav(path.join(DIR, `${t} Band - ${t}.wav`), 60, 300 + i * 40));
		await inv('add_local_folder', { path: DIR });
		const songs = await until(async () => {
			const s = (await inv('get_local_library')).songs.filter((x) => WORDS.includes(x.title));
			return s.length === WORDS.length ? s : null;
		}, { msg: 'ten local songs' });
		const file = fs.readdirSync(DATA).find((f) => f.endsWith('.sqlite') || f.endsWith('.db'));
		const db = new DatabaseSync(path.join(DATA, file), { timeout: 15_000 });
		const t = Math.floor(Date.now() / 1000);
		for (const [i, s] of songs.entries()) {
			db.prepare('INSERT OR REPLACE INTO listen_songs(video_id, song_json) VALUES(?, ?)').run(s.video_id, JSON.stringify(s));
			for (let k = 0; k < 3; k++) db.prepare('INSERT INTO listens(video_id, played_at, secs) VALUES(?, ?, 60)').run(s.video_id, t - 3600 * (k + 1) - i * 60);
		}
		db.close();
	});
	after(restore);

	it('[#9] a song picked in a shuffled Your Mix: shuffle stays on, the rest is shuffled', async () => {
		const id = `dailymix:${WORDS.map((w) => `${w.toLowerCase()} band`).join(',')}`;
		await link(`/mix/${encodeURIComponent(id)}?title=${encodeURIComponent('Your Mix 1')}`);
		await $('[data-track-row]').waitForDisplayed({ timeout: 60_000 });
		await sleep(1000);
		await shot('mix-page');
		// In order first: the list as the page shows it.
		const list = ahead0(await pick((await titles())[0]));
		assert.ok(list.length >= 10, `the mix holds the ten songs (${list})`);
		const bar = await $('[aria-label="Now playing bar"] button[aria-label*="huffle"]');
		await bar.click();
		await until(async () => (await queue()).shuffle, { msg: 'shuffle on' });
		const picks = [list[4], list[2], list[7]];
		let inOrder = 0;
		for (const p of picks) {
			const q = await pick(p);
			await shot(`picked-${p}`);
			assert.equal(q.sourceName, 'Your Mix 1');
			assert.equal(q.shuffle, true, `${p}: shuffle stayed on`);
			assert.deepEqual([...ahead(q)].sort(), list.filter((t) => t !== p).sort(), `${p}: every other song is up next`);
			if (JSON.stringify(ahead(q).slice(0, 2)) === JSON.stringify(list.slice(list.indexOf(p) + 1, list.indexOf(p) + 3))) inOrder += 1;
		}
		assert.ok(inOrder < picks.length, 'what follows is not the list order');
	});

	it('[#9] shuffle off: a song picked in the mix still plays it in order', async () => {
		await inv('toggle_shuffle');
		const list = await titles();
		const q = await pick(list[3]);
		assert.equal(q.shuffle, false);
		assert.deepEqual(ahead(q), list.slice(4));
	});

	it('[#10] YouTube cut off, network up: search says it cannot reach YouTube, and shows the library', async () => {
		await cutYouTube();
		await type('Cobalt');
		await sleep(12_000);
		await shot('dropdown-unreachable');
		const drop = await browser.execute(() => document.querySelector('#search-listbox')?.innerText ?? '');
		assert.ok(!/Showing results for/.test(drop), `the dropdown claims a correction: ${drop}`);
		await browser.keys('Enter');
		const text = await until(async () => {
			const t = await main();
			return /Can't reach YouTube right now|You're offline/.test(t) ? t : null;
		}, { timeout: 90_000, msg: 'the notice' });
		await shot('search-unreachable');
		assert.match(text, /Can't reach YouTube right now\. Showing results from your library and downloads\./);
		assert.doesNotMatch(text, /You're offline/);
		assert.match(text, /Cobalt/, 'the local song is there');
	});

	it('[#10] Offline Mode on: search still says "You\'re offline"', async () => {
		await inv('downloads_set_settings', { patch: { offlineMode: true } });
		const c = await inv('search_overview', { query: 'Harbor', recordHistory: false });
		await inv('downloads_set_settings', { patch: { offlineMode: false } });
		assert.equal(c.correction?.kind, 'offline');
		assert.ok(c.songs.some((x) => x.title === 'Harbor'), 'the local song is there');
	});

	it('[#10] YouTube back: search answers with real results and no notice', async () => {
		restore();
		await sleep(3000);
		const text = await until(async () => {
			await type('Blinding Lights The Weeknd');
			await browser.keys('Enter');
			await sleep(12_000);
			const t = await main();
			return /The Weeknd/.test(t) && !/Can't reach YouTube/.test(t) ? t : null;
		}, { timeout: 150_000, msg: 'real results' });
		await shot('search-back');
		assert.doesNotMatch(text, /You're offline/);
	});
});

const titles = () =>
	browser.execute(
		(words) =>
			[...document.querySelectorAll('[data-track-row]')]
				.map((r) => words.find((w) => new RegExp(`\\b${w}\\b`).test(r.innerText)))
				.filter(Boolean),
		WORDS
	);
/** The whole list, in queue order. */
const ahead0 = (q) => q.items.map((s) => s.title).filter((t) => WORDS.includes(t));
