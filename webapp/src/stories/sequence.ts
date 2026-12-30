/**
 * A repeatable sequence in [0, 1), so a story with hundreds of values draws the same picture on
 * every run. A Lehmer generator in plain arithmetic: its state stays below 2^31, so the product
 * stays an exact integer.
 */
export function sequence(seed: number): () => number {
	let state = (seed * 7919 + 104_729) % 2_147_483_647;
	return () => {
		state = (state * 48_271) % 2_147_483_647;
		return state / 2_147_483_647;
	};
}
