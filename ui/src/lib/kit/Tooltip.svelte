<script lang="ts" module>
	type Handler = (e: Event) => void;
	/** What bits-ui puts on a trigger at rest. */
	const REST = { 'data-state': 'closed', 'data-tooltip-trigger': '', tabindex: 0, type: 'button' };
</script>

<script lang="ts">
	/**
	 * Spotify tooltip: #282828, 14px white, 4px 8px padding, radius 4, menu shadow, no arrow.
	 * ~500ms open delay, instant between neighbours (the <Tooltip.Provider> in the root layout sets
	 * the delays). Above the trigger by default; top-bar buttons pass side="bottom".
	 *
	 * Wrap any element: the `trigger` snippet receives `props` to spread on your own button so no
	 * extra DOM is added:
	 *   <Tooltip text="Shuffle">{#snippet trigger(props)}<button {...props}>…</button>{/snippet}</Tooltip>
	 *
	 * The tooltip itself (TooltipTip, bits-ui) mounts when its trigger is first hovered or focused.
	 * Every card, track row and icon button has one or more, and building them all up front was
	 * over half the script time of opening Home.
	 */
	import { untrack, type Snippet } from 'svelte';
	import TooltipTip from './TooltipTip.svelte';

	let {
		text,
		side = 'top',
		sideOffset = 8,
		disabled = false,
		trigger
	}: {
		text: string | undefined | null;
		side?: 'top' | 'bottom' | 'left' | 'right';
		sideOffset?: number;
		disabled?: boolean;
		trigger: Snippet<[Record<string, unknown>]>;
	} = $props();

	let armed = $state(false);
	let live = $state.raw<Record<string, unknown> | null>(null);
	/** Events that came while bits-ui was mounting, for its own handlers to get in order. */
	let early: [string, Event][] = [];

	const arm = (name: string) => (e: Event) => {
		early.push([name, e]);
		armed = true;
	};
	const follow = (name: string) => (e: Event) => {
		if (early.length) early.push([name, e]);
	};
	const rest = {
		...REST,
		onpointerenter: arm('onpointerenter'),
		onpointermove: arm('onpointermove'),
		onfocus: arm('onfocus'),
		onpointerdown: follow('onpointerdown'),
		onpointerleave: follow('onpointerleave'),
		onblur: follow('onblur')
	};

	$effect(() => {
		const props = live;
		if (!props || !early.length) return;
		const events = early;
		early = [];
		untrack(() => {
			for (const [name, e] of events) (props[name] as Handler)(e);
		});
	});
</script>

{@render trigger(!text || disabled ? {} : (live ?? rest))}
{#if armed && text && !disabled}
	<TooltipTip {text} {side} {sideOffset} onprops={(p) => (live = p)} />
{/if}
