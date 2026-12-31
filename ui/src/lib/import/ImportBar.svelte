<script lang="ts">
	/**
	 * The Spotify import at the foot of Your Library while it runs or waits for you: how far it is,
	 * and a click opens its dialog again. The collapsed rail shows the icon and the percentage. It
	 * goes away when the import ends; the toasts in import.svelte.ts say how it ended.
	 */
	import { t } from '$lib/i18n.svelte';
	import { clockTime, dismissImport, imp } from '$lib/import.svelte';
	import { importBar } from '$lib/importbar';
	import { confirmDialog } from '$lib/kit/confirm.svelte';
	import Icon from '$lib/kit/Icon.svelte';
	import IconButton from '$lib/kit/IconButton.svelte';
	import Tooltip from '$lib/kit/Tooltip.svelte';
	import CheckCircleIcon from 'phosphor-svelte/lib/CheckCircleIcon';
	import DownloadSimpleIcon from 'phosphor-svelte/lib/DownloadSimpleIcon';
	import XIcon from 'phosphor-svelte/lib/XIcon';

	let { collapsed = false }: { collapsed?: boolean } = $props();

	const bar = $derived(importBar(imp.snapshot));
	const ready = $derived(bar?.line === 'review');
	const text = $derived(
		bar && imp.snapshot
			? t(`import.pill_${bar.line}`, {
					done: imp.snapshot.done.toLocaleString(),
					total: imp.snapshot.total.toLocaleString(),
					time: clockTime(imp.snapshot.waitingUntil ?? 0)
				})
			: ''
	);

	async function stop() {
		const yes = await confirmDialog({
			title: t('import.stop_title'),
			body: t('import.stop_desc'),
			confirmLabel: t('import.stop_confirm')
		});
		if (yes) dismissImport();
	}
</script>

{#snippet line()}
	{#if bar && !ready}
		<span class="absolute inset-x-0 bottom-0 h-0.5 bg-progress-track">
			<span class="block h-full bg-accent transition-[width] duration-300" style="width: {bar.percent}%"></span>
		</span>
	{/if}
{/snippet}

{#if bar && collapsed}
	<div class="shrink-0 px-2 pb-2">
		<Tooltip {text} side="right">
			{#snippet trigger(props)}
				<button
					{...props}
					type="button"
					aria-label={text}
					data-import-bar
					class="relative flex h-14 w-full flex-col items-center justify-center gap-1 overflow-hidden rounded-md bg-bg-highlight text-xs font-bold text-white tabular-nums hover:bg-bg-elevated-highlight"
					onclick={() => (imp.open = true)}
				>
					<Icon icon={ready ? CheckCircleIcon : DownloadSimpleIcon} size={20} fill={ready} class={ready ? 'text-accent' : ''} />
					{#if !ready}{bar.percent}%{/if}
					{@render line()}
				</button>
			{/snippet}
		</Tooltip>
	</div>
{:else if bar}
	<div class="shrink-0 px-2 pb-2">
		<div class="relative flex h-12 items-center overflow-hidden rounded-md bg-bg-highlight hover:bg-bg-elevated-highlight">
			<button
				type="button"
				data-import-bar
				class="flex h-full min-w-0 flex-1 items-center gap-3 px-3 text-left text-sm font-bold text-white tabular-nums"
				onclick={() => (imp.open = true)}
			>
				<Icon icon={ready ? CheckCircleIcon : DownloadSimpleIcon} size={20} fill={ready} class="shrink-0 {ready ? 'text-accent' : ''}" />
				<span class="truncate">{text}</span>
			</button>
			<!-- Until you finish it or stop it, a matched import waits. -->
			{#if ready}<IconButton icon={XIcon} label={t('import.stop_confirm')} iconSize={16} class="mr-1" onclick={stop} />{/if}
			{@render line()}
		</div>
	</div>
{/if}
