<script lang="ts">
	/** Passes bits-ui's trigger props up to <Tooltip> (snippets can only pass values down). */
	let {
		props,
		onprops
	}: {
		props: Record<string, unknown>;
		onprops: (props: Record<string, unknown> | null) => void;
	} = $props();

	$effect.pre(() => onprops(props));
	$effect.pre(() => () => onprops(null));
</script>
