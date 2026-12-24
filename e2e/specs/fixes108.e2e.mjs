// What listeners reported on 1.0.7, on the INSTALLED app (Windows / Linux):
//   - a new search lists the new search's results, under every filter, also while the last one is
//     still on its way, and finds its own way back when YouTube returns;
//   - playlists you made can be downloaded (publik #6);
//   - an album's title keeps one size at any window size (#6).
// Run it alone: E2E_SPEC=./specs/fixes108.e2e.mjs
import { spawnSync } from 'node:child_process';
import dns from 'node:dns/promises';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import assert from 'node:assert/strict';
import * as sys from '../lib/os.mjs';

const OUT = path.resolve(process.env.E2E_OUT || 'out');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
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
	await browser.saveScreenshot(path.join(OUT, 'shots', `f${String(n).padStart(2, '0')}-${name}.png`)).catch(() => {});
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
async function type(q) {
	const box = await $('[aria-label="Songs, artists or podcasts"]');
	await box.click();
	await box.setValue(q);
	await browser.keys('Enter');
}
const main = () => browser.execute(() => document.querySelector('main')?.innerText ?? '');
const chip = (label) =>
	browser.execute((l) => {
		const b = [...document.querySelectorAll('main button, main a')].find((x) => x.innerText.trim() === l);
		b?.click();
		return !!b;
	}, label);
const has = (word) => async () => ((await main()).includes(word) ? await main() : null);

const HOSTS = ['music.youtube.com', 'www.youtube.com', 'youtube.com', 'youtubei.googleapis.com', 'm.youtube.com'];
const run = (cmd, args) => {
	const r = spawnSync(cmd, args, { encoding: 'utf8' });
	if (r.status !== 0) throw new Error(`${cmd} ${args.join(' ')}: ${r.stderr || r.stdout}`);
};
const undo = [];
/** YouTube stops answering (packets dropped, nothing refused), the rest of the network left alone. */
async function cutYouTube() {
	if (sys.IS_WIN) {
		run('powershell.exe', ['-NoProfile', '-Command', `New-NetFirewallRule -DisplayName e2e-cut -Direction Outbound -Program '${process.env.SPOTLESS_APP}' -Action Block | Out-Null`]);
		undo.push(() => run('powershell.exe', ['-NoProfile', '-Command', 'Remove-NetFirewallRule -DisplayName e2e-cut']));
		return;
	}
	const ips = new Set();
	for (let i = 0; i < 5; i++) for (const h of HOSTS) for (const ip of await dns.resolve4(h).catch(() => [])) ips.add(ip);
	fs.copyFileSync('/etc/hosts', path.join(os.tmpdir(), 'hosts.e2e'));
	const [one] = ips;
	run('sudo', ['sh', '-c', `echo '${one} ${HOSTS.join(' ')}' >> /etc/hosts`]);
	undo.push(() => run('sudo', ['cp', path.join(os.tmpdir(), 'hosts.e2e'), '/etc/hosts']));
	for (const ip of ips)
		for (const p of ['tcp', 'udp']) {
			const rule = ['-d', ip, '-p', p, '--dport', '443', '-j', 'DROP'];
			run('sudo', ['iptables', '-I', 'OUTPUT', ...rule]);
			undo.push(() => run('sudo', ['iptables', '-D', 'OUTPUT', ...rule]));
		}
}
function restore() {
	for (const u of undo.splice(0)) u();
}

describe('1.0.8 fixes', () => {
	before(async () => {
		await until(async () => (await browser.getWindowHandles()).length > 0 && (await toMain()), { timeout: 90_000, msg: 'main window' });
		await $('[aria-label="Now playing bar"]').waitForDisplayed({ timeout: 60_000 });
		for (let i = 0; i < 6; i++) {
			const b = await $('//button[normalize-space(.)="Not now"]');
			if (await b.isDisplayed().catch(() => false)) await browser.execute((x) => x.click(), b);
			await sleep(700);
		}
	});
	after(restore);

	it('[search] a new search under each filter lists its own results', async () => {
		await type('Queen');
		await until(has('Queen'), { timeout: 60_000, msg: 'Queen' });
		for (const f of ['Artists', 'Albums', 'Songs', 'Playlists']) {
			await until(() => chip(f), { msg: `${f} filter` });
			await sleep(2500);
			for (const [q, word, old] of [['Metallica', 'Metallica', 'Freddie Mercury'], ['Nina Simone', 'Nina Simone', 'Metallica']]) {
				await type(q);
				await sleep(700);
				const text = await until(has(word), { timeout: 60_000, msg: `${q} under ${f}` });
				await sleep(1500);
				await shot(`${f}-${q}`);
				assert.ok(!(await main()).includes(old), `${f}: ${old} is still listed under ${q}: ${text.slice(0, 200)}`);
			}
		}
	});

	it('[search] typed over while the last search is still on its way', async () => {
		await until(() => chip('Artists'), { msg: 'Artists filter' });
		for (const q of ['Abba', 'Coldplay', 'Eminem', 'Rihanna']) {
			await type(q);
			await sleep(350);
		}
		await type('Daft Punk');
		// The artist's card, not just the words somewhere on the page.
		await until(async () => /Daft Punk\s+Artist/.test(await main()), { timeout: 30_000, msg: 'the last search' });
		assert.ok(!/(Abba|Coldplay|Eminem|Rihanna)\s+Artist/i.test(await main()), 'an earlier search is listed');
		await shot('typed-over');
	});

	it('[search] YouTube goes quiet: the old results go, and the new ones come by themselves once it is back', async () => {
		await until(() => chip('All'), { msg: 'All' });
		await type('Queen');
		await until(has('Bohemian Rhapsody'), { timeout: 60_000, msg: 'Queen songs' });
		await cutYouTube();
		await type('Quincy Jones');
		await sleep(2500);
		await shot('cut-loading');
		assert.ok(!(await main()).includes('Bohemian Rhapsody'), 'Queen is still listed under Quincy Jones');
		await until(has("Can't reach YouTube"), { timeout: 45_000, msg: 'the notice, in bounded time' });
		await shot('cut-notice');
		restore();
		// Nobody touches anything.
		await until(async () => /Quincy Jones/.test(await main()) && !/Can't reach YouTube/.test(await main()), { timeout: 60_000, msg: 'real results by themselves' });
		await shot('back');
	});

	it('[publik #6] a playlist you made has Download, on its page and in its menu', async () => {
		const id = await inv('create_playlist', { title: 'E2E mine', local: true });
		const song = (await inv('search_overview', { query: 'Daft Punk One More Time', recordHistory: false })).songs[0];
		await inv('add_to_local_playlist', { playlistId: id, items: [song] });
		await link(`/playlist/${encodeURIComponent(id)}`);
		const button = await $('main [aria-label="Download"], main [aria-label^="Nothing to download"]');
		await button.waitForDisplayed({ timeout: 30_000 });
		await browser.execute((x) => x.click(), await $('main [aria-label^="More options for"]'));
		await until(async () => /(^|\n)Download(\n|$)/.test(await browser.execute(() => [...document.querySelectorAll('[role="menu"]')].map((m) => m.innerText).join('\n'))), { msg: 'Download in the menu' });
		await shot('own-playlist-menu');
		await browser.keys('Escape');
		await browser.execute((x) => x.click(), button);
		await until(async () => (await inv('downloads_snapshot')).collections.some((c) => c.id === id), { msg: 'the playlist in Downloads' });
		await shot('own-playlist-downloading');
		await inv('downloads_remove', { id }).catch(() => {});
	});

	it('[#6] an album title keeps its size at the top of the page, at any window size', async () => {
		const album = (await inv('search_page', { query: 'Certified Lover Boy Drake', filter: 'albums' })).items.find((i) => /Certified Lover Boy/i.test(i.title));
		await link(`/album/${encodeURIComponent(album.id)}`);
		await $('main h1').waitForDisplayed({ timeout: 60_000 });
		for (const [w, h] of [[1400, 900], [1200, 760], [1080, 700], [980, 640], [900, 620]]) {
			await browser.setWindowSize(w, h).catch(() => {});
			await sleep(900);
			const sizes = await browser.executeAsync((done) => {
				const seen = [];
				const end = performance.now() + 1500;
				(function look() {
					const t = document.querySelector('main h1');
					const k = `${getComputedStyle(t).fontSize}/${Math.round(t.getBoundingClientRect().height)}`;
					if (seen.at(-1) !== k) seen.push(k);
					performance.now() < end ? requestAnimationFrame(look) : done(seen);
				})();
			});
			await shot(`album-${w}`);
			assert.equal(sizes.length, 1, `${w}x${h}: the title went ${sizes.join(' → ')}`);
		}
	});
});
