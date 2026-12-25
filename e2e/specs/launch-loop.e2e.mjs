// Launches the app again and again as a first-run user (its data wiped) and uses the search box,
// to count how often the page crashes or hangs. Linux only. LAUNCHES sets the number of rounds.
import assert from 'node:assert/strict';
import { execSync } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';

const ROUNDS = Number(process.env.LAUNCHES || 25);
const ID = 'app.spotless.desktop';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const wipe = () => {
	for (const d of ['.local/share', '.config', '.cache']) fs.rmSync(path.join(os.homedir(), d, ID), { recursive: true, force: true });
};
const crashes = () => {
	try {
		return execSync('sudo dmesg | grep -iE "segfault|trap |oom|killed process|WebKit" | tail -5; ps -eo pid,stat,pcpu,rss,etimes,comm | grep -iE "spotless|WebKit"', { encoding: 'utf8' });
	} catch (e) {
		return String(e.stdout ?? e);
	}
};

async function toMain() {
	const end = Date.now() + 60_000;
	while (Date.now() < end) {
		for (const h of await browser.getWindowHandles()) {
			await browser.switchToWindow(h);
			const ok = await browser.execute(() => window.__TAURI_INTERNALS__?.metadata?.currentWebview?.label === 'main').catch(() => false);
			if (ok) return;
		}
		await sleep(500);
	}
	throw new Error('main webview not found');
}

describe('Launch loop', () => {
	for (let i = 1; i <= ROUNDS; i++) {
		it(`launch ${i}`, async () => {
			let step = 'start';
			const t0 = Date.now();
			try {
				if (i > 1) {
					await browser.deleteSession().catch(() => {});
					await sleep(1000);
					wipe();
					await browser.reloadSession();
				}
				step = 'main window';
				await toMain();
				await $('[aria-label="Now playing bar"]').waitForDisplayed({ timeout: 60_000 });
				step = 'welcome dialogs';
				for (let k = 0; k < 8; k++) {
					const b = await $('//button[normalize-space(.)="Not now"]');
					if (await b.isExisting()) await b.click();
					await sleep(700);
				}
				step = 'search box';
				const box = await $('[aria-label="Songs, artists or podcasts"]');
				await box.click();
				await box.setValue('blinding li');
				await sleep(3000);
				step = 'still answering';
				assert.equal(await browser.execute(() => document.querySelector('[aria-label="Songs, artists or podcasts"]').value), 'blinding li');
				console.log(`LAUNCH ${i} ok ${Date.now() - t0} ms`);
			} catch (e) {
				console.log(`LAUNCH ${i} FAILED at "${step}" after ${Date.now() - t0} ms: ${String(e.message).slice(0, 200)}\n${crashes()}`);
				throw e;
			}
		});
	}
});
