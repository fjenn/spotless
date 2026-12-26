// Launches the app again and again as a first-run user (its data wiped) and uses the search box,
// to count how often the page crashes or hangs. Linux only. LAUNCHES sets the number of rounds.
import assert from 'node:assert/strict';
import { execSync, spawn } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';

const ROUNDS = Number(process.env.LAUNCHES || 25);
const ID = 'app.spotless.desktop';
/** JavaScriptCore switches to try, out of the run's tag: `x-JSC_useHandlerIC=0-1`. The app has to
 *  start with them, so round 1 (the session the runner opened) is left out. */
const JSC = [...(process.env.TAG ?? '').matchAll(/(JSC_\w+)=(\w+)/g)];
for (const [, k, v] of JSC) process.env[k] = v;
const SCRIPTS = path.resolve(import.meta.dirname, '../scripts');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const wipe = () => {
	for (const d of ['.local/share', '.config', '.cache']) fs.rmSync(path.join(os.homedir(), d, ID), { recursive: true, force: true });
};
const sh = (c, timeout = 60_000) => {
	try {
		return execSync(c, { encoding: 'utf8', timeout, stdio: ['ignore', 'pipe', 'ignore'], shell: '/bin/bash' });
	} catch (e) {
		return String(e.stdout ?? '');
	}
};
/** Stacks of every web process and of the app's main thread, while they are stuck. */
const stacks = () =>
	sh(`for p in $(pgrep WebKitWebProces) $(pgrep -x spotless); do echo "--- $p $(ps -o etimes=,pcpu=,stat=,comm= -p $p)"; sudo timeout 25 gdb -p $p -batch -ex "thread apply all bt 22" 2>/dev/null | grep -aE "^#|^Thread" | cut -c1-170 | head -90; done`, 90_000);
const crashes = () =>
	[
		'samples (pid age cpu rss):', sh('tail -45 /tmp/samples.txt'),
		'kernel:', sh('sudo dmesg | grep -iE "segfault|trap |oom|killed process|WebKit" | tail -5'),
		'cores:', sh(`for c in $(ls -t /tmp/cores/* 2>/dev/null | head -2); do echo "$c"
			exe=/usr/lib/x86_64-linux-gnu/webkit2gtk-4.1/WebKitWebProcess; libs=/nowhere
			if [[ "$SPOTLESS_APP" == *.AppImage ]]; then
				[ -d /tmp/ai/squashfs-root ] || (mkdir -p /tmp/ai && cd /tmp/ai && "$SPOTLESS_APP" --appimage-extract >/dev/null)
				exe=$(find /tmp/ai/squashfs-root -name WebKitWebProcess -type f | head -1); libs=/tmp/ai/squashfs-root/usr/lib:/tmp/ai/squashfs-root/usr/lib/x86_64-linux-gnu
			fi
			sudo timeout 110 gdb -batch -iex "set solib-search-path $libs" -ex "bt 30" -x ${SCRIPTS}/jsc-rope.py "$exe" "$c" 2>&1 | grep -avE "^(\\[New LWP|warning|Core was)" | cut -c1-420 | head -150; done`, 240_000),
		'app log:', sh(`find ~/.local/share/${ID} ~/.config/${ID} ~/.cache/${ID} -name "*.log" -exec tail -40 {} + | cut -c1-220`)
	].join('\n');
/** After a crash the driver never answers again: start over with a new one. */
const freshDriver = async () => {
	sh('pkill -9 -x tauri-driver; pkill -9 WebKitWebDriver; pkill -9 -x spotless; pkill -9 Spotless.AppIma; pkill -9 WebKitWebProces; pkill -9 WebKitNetworkPr; rm -f /tmp/cores/*');
	await sleep(2000);
	spawn(path.join(os.homedir(), '.cargo/bin/tauri-driver'), [], { stdio: 'ignore', detached: true }).unref();
	await sleep(3000);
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
	let broken = false;
	before(() => {
		sh('sudo apt-get install -y -qq gdb file; mkdir -p /tmp/cores; chmod 777 /tmp/cores; sudo sysctl -w kernel.core_pattern=/tmp/cores/%e.%p kernel.yama.ptrace_scope=0', 180_000);
		sh('for p in $(pgrep tauri-driver) $(pgrep WebKitWebDriver) $(pgrep -x spotless) $(pgrep WebKitWebProces); do sudo prlimit --core=unlimited:unlimited --pid $p; done');
		spawn('bash', ['-c', 'while sleep 1; do echo "$(date +%T) $(ps -eo pid=,etimes=,pcpu=,rss=,comm= | grep -E "WebKitWebP|spotless" | tr -s " " | tr "\n" "|")"; done > /tmp/samples.txt'], { stdio: 'ignore', detached: true }).unref();
	});
	for (let i = 1; i <= ROUNDS; i++) {
		it(`launch ${i}`, async () => {
			if (JSC.length && i === 1) return void (broken = true);
			let step = 'start';
			const t0 = Date.now();
			let hung;
			const slow = () => {
				hung = setTimeout(() => console.log(`LAUNCH ${i} SLOW at "${step}" after ${Date.now() - t0} ms\n${stacks()}`), 16_000);
			};
			try {
				if (i > 1) {
					if (broken) await freshDriver();
					else await browser.deleteSession().catch(() => {});
					broken = false;
					await sleep(1000);
					wipe();
					slow();
					await browser.reloadSession();
				}
				step = 'main window';
				await toMain();
				await $('[aria-label="Now playing bar"]').waitForDisplayed({ timeout: 60_000 });
				if (JSC.length && i === 2) console.log('SWITCHES in the web process:', sh('for p in $(pgrep WebKitWebProces); do sudo cat /proc/$p/environ | tr "\\0" "\\n" | grep ^JSC_; done'));
				step = 'welcome dialogs';
				for (let k = 0; k < 8; k++) {
					const b = await $('//button[normalize-space(.)="Not now"]');
					if (await b.isExisting()) await b.click().catch(() => browser.execute((x) => x.click(), b));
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
				broken = true;
				throw e;
			} finally {
				clearTimeout(hung);
			}
		});
	}
});
