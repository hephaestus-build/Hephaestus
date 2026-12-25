/**
 * The resting body of Hephaestus: two limbs, each an outline over the height. Every other file here
 * bends, moves or lights this outline.
 */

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

/** How many heights an outline has, and the highest one. */
export const SAMPLES = 160;
export const TOP = 4.75;
const overHeight = (value: (y: number) => number) =>
	Float32Array.from({ length: SAMPLES }, (_, i) => value((i / (SAMPLES - 1)) * TOP));
export const HEIGHTS = overHeight((y) => y);

/** The value of an outline between two samples. */
export function sample(outline: Float32Array, y: number): number {
	const position = clamp((y / TOP) * (SAMPLES - 1), 0, SAMPLES - 1.001);
	const i = Math.floor(position);
	return mix(outline[i] ?? 0, outline[i + 1] ?? 0, position - i);
}

/** A limb. The gas leaves it at `base` and climbs to `end`. */
export interface Limb {
	base: number;
	/** The height where a swelling is strongest. */
	peak: number;
	end: number;
	x: Float32Array;
	z: Float32Array;
	/** Half the width. Zero and less: the limb is not there at this height. */
	width: Float32Array;
	/** Depth divided by width. */
	depth: Float32Array;
	/** The height of the body that has the same color. */
	colorHeight: (y: number) => number;
}

/**
 * The body: height, half width, half depth, center x, center z.
 * `webapp/brand/flame-light.py` renders `light.webp` from these numbers. Render it again after a change.
 */
type Ring = [y: number, width: number, depth: number, x: number, z: number];
const BODY: Ring[] = [
	[-0.008, 0, 0, -0.078, 0],
	[0.01, 0.427, 0.388, -0.076, 0],
	[0.123, 0.802, 0.586, -0.057, 0],
	[0.492, 1.083, 0.813, -0.018, 0],
	[0.932, 1.147, 0.849, 0.005, 0.006],
	[1.32, 0.97, 0.772, -0.03, 0.026],
	[1.66, 0.73, 0.65, -0.16, 0.1],
	[1.95, 0.545, 0.51, -0.16, 0.12],
	[2.19, 0.385, 0.32, 0.05, 0.13],
	[2.41, 0.225, 0.17, 0.33, 0.14],
	[2.6, 0.1, 0.08, 0.47, 0.15],
	[2.76, 0.02, 0.018, 0.49, 0.15],
	[2.79, 0, 0, 0.488, 0.15],
];

const STEPS = 600;
/** The rings as one uniform cubic B-spline, sampled densely. */
const dense = Array.from({ length: STEPS + 1 }, (_, s) => {
	const at = (s / STEPS) * (BODY.length - 1);
	const i = Math.floor(at);
	const u = at - i;
	const ring = (offset: number) =>
		BODY.at(clamp(i + offset, 0, BODY.length - 1)) ?? [0, 0, 0, 0, 0];
	const weights = [
		(1 - u) ** 3 / 6,
		(3 * u ** 3 - 6 * u * u + 4) / 6,
		(-3 * u ** 3 + 3 * u * u + 3 * u + 1) / 6,
		u ** 3 / 6,
	];
	const [y, width, depth, x, z] = [0, 1, 2, 3, 4].map((column) =>
		weights.reduce((sum, weight, k) => sum + weight * (ring(k - 1)[column] ?? 0), 0),
	);
	return { y: y ?? 0, width: width ?? 0, depth: depth ?? 0, x: x ?? 0, z: z ?? 0 };
});

function bodyAt(y: number) {
	if (y > 2.78) {
		return { x: 0.488, z: -0.15, width: (2.78 - y) * 0.6, depth: 0.85 };
	}
	if (y < 0) {
		return { x: -0.078, z: 0, width: 0.35 + y * 4, depth: 0.9 };
	}
	const above = Math.max(
		1,
		dense.findIndex((ring) => ring.y > y),
	);
	const low = dense[above - 1] ?? dense[0];
	const high = dense[above] ?? low;
	if (low === undefined || high === undefined) {
		throw new Error("The body has no rings.");
	}
	const u = clamp((y - low.y) / Math.max(1e-6, high.y - low.y));
	const width = mix(low.width, high.width, u);
	return {
		x: mix(low.x, high.x, u),
		z: -mix(low.z, high.z, u),
		width,
		depth: clamp(mix(low.depth, high.depth, u) / Math.max(width, 0.02), 0.7, 1),
	};
}

/** The second tongue: height, center x, center z, half width. */
const TONGUE: [y: number, x: number, z: number, width: number][] = [
	[0.75, -0.42, 0.1, 0.42],
	[1.15, -0.5, 0.13, 0.42],
	[1.5, -0.58, 0.12, 0.36],
	[1.8, -0.63, 0.08, 0.265],
	[2.05, -0.6, 0.04, 0.165],
	[2.25, -0.51, 0.02, 0.085],
	[2.42, -0.38, 0, 0.025],
	[2.5, -0.31, 0, 0],
];

/** One column of the tongue as a Catmull-Rom curve through its points. */
function tongueAt(y: number, column: 1 | 2 | 3): number {
	const last = TONGUE.length - 1;
	const next = TONGUE.findIndex((point) => point[0] >= y);
	const i = clamp((next === -1 ? last : next) - 1, 0, last - 1);
	const point = (offset: number) => TONGUE.at(clamp(i + offset, 0, last)) ?? [0, 0, 0, 0];
	const [before, from, to, after] = [point(-1), point(0), point(1), point(2)];
	const span = to[0] - from[0];
	const slope = (a: typeof from, b: typeof from) =>
		b[0] - a[0] > 1e-6 ? ((b[column] - a[column]) / (b[0] - a[0])) * span : 0;
	const u = clamp((y - from[0]) / span);
	return (
		(2 * u ** 3 - 3 * u * u + 1) * from[column] +
		(u ** 3 - 2 * u * u + u) * slope(before, to) +
		(3 * u * u - 2 * u ** 3) * to[column] +
		(u ** 3 - u * u) * slope(from, after)
	);
}

function tongueWidth(y: number): number {
	const [first, last] = [TONGUE[0], TONGUE.at(-1)];
	if (first !== undefined && y < first[0]) {
		return first[3] - (first[0] - y) * 1.2;
	}
	return last !== undefined && y > last[0] ? (last[0] - y) * 0.6 : tongueAt(y, 3);
}

export const body: Limb = {
	base: 1.36,
	peak: 2.34,
	end: 2.79,
	x: overHeight((y) => bodyAt(y).x),
	z: overHeight((y) => bodyAt(y).z),
	width: overHeight((y) => bodyAt(y).width),
	depth: overHeight((y) => bodyAt(y).depth),
	colorHeight: (y) => y,
};

export const tongue: Limb = {
	base: 1.3,
	peak: 2.12,
	end: 2.5,
	x: overHeight((y) => tongueAt(y, 1)),
	z: overHeight((y) => tongueAt(y, 2)),
	width: overHeight(tongueWidth),
	depth: overHeight(() => 0.9),
	// Its lower part shares the color of the body. Above that, it runs through the same colors in less height.
	colorHeight: (y) => mix(Math.min(y, 1.2), 2.79, clamp((y - 1.2) / 1.3) ** 0.9),
};
