export const clamp = (value: number, low = 0, high = 1) => Math.min(high, Math.max(low, value));
export const smooth = (value: number) => {
	const t = clamp(value);
	return t * t * (3 - 2 * t);
};
export const mix = (a: number, b: number, t: number) => a + (b - a) * t;
export const hash = (seed: number) => {
	const value = Math.sin(seed * 127.1 + 11.7) * 43_758.5453;
	return value - Math.floor(value);
};
/** Smooth noise from -1 to 1. It never repeats like a loop. */
export const drift = (time: number, seed: number) => {
	const i = Math.floor(time);
	return 2 * mix(hash(i + seed * 57), hash(i + 1 + seed * 57), smooth(time - i)) - 1;
};
