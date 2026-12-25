<script lang="ts">
	/** The bits-ui half of <Tooltip>, mounted by it the first time its trigger is used. Renders no
	 *  trigger: it hands the trigger's live props to `onprops`, and Tooltip spreads them on its own. */
	import { Tooltip } from 'bits-ui';
	import TooltipRelay from './TooltipRelay.svelte';

	let {
		text,
		side,
		sideOffset,
		onprops
	}: {
		text: string;
		side: 'top' | 'bottom' | 'left' | 'right';
		sideOffset: number;
		onprops: (props: Record<string, unknown> | null) => void;
	} = $props();
</script>

<Tooltip.Root disableHoverableContent>
	<Tooltip.Trigger>
		{#snippet child({ props })}
			<TooltipRelay {props} {onprops} />
		{/snippet}
	</Tooltip.Trigger>
	<Tooltip.Portal>
		<Tooltip.Content
			{side}
			{sideOffset}
			collisionPadding={8}
			class="z-[1060] max-w-[300px] rounded-sm bg-bg-menu px-2 py-1 text-sm text-white shadow-menu data-[state=delayed-open]:animate-in data-[state=delayed-open]:fade-in-0 data-[state=closed]:animate-out data-[state=closed]:fade-out-0 duration-100"
		>
			{text}
		</Tooltip.Content>
	</Tooltip.Portal>
</Tooltip.Root>
