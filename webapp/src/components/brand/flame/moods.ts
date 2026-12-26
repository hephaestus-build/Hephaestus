import { clamp } from "./math";

/** Each prop overrides that part of the mood. Remove it to return to the preset. */
export interface FlameControls {
	/** Eye direction, from -1 to 1 on each axis. Positive values look right and up. */
	gaze: { x: number; y: number };
	/** How far the eyes open between blinks, from 0 to 1.4. */
	eyeOpenness: number;
	/** Bends the eyes from open ovals at 0 to smiling arcs at 1. */
	squint: number;
	/** Closes one eye. -1 closes the left eye in the front view, 1 the right. */
	wink: number;
	/** Tilts the line of the eyes. 1 raises the right eye, -1 the left. */
	tilt: number;
	/** Bend to the side, from -0.4 to 0.4. */
	lean: number;
	/** Height relative to rest, from 0.78 to 1.2. */
	stretch: number;
	/** Heat of the gas, from 0 to 2. */
	warmth: number;
	/** Speed of the gas, from 0 to 2. Blinks and reactions keep their own time. */
	speed: number;
	/** Rate of rising flames and sparks, from 0 to 1. Gestures can also release them. */
	embers: number;
	/** How much the pointer guides the gaze, from 0 to 1. */
	attention: number;
}

const calm = {
	gaze: { x: 0, y: 0 },
	eyeOpenness: 1,
	squint: 0,
	wink: 0,
	tilt: 0,
	lean: 0,
	stretch: 1,
	warmth: 1,
	speed: 1,
	embers: 0,
	attention: 1,
} satisfies FlameControls;

export const MOODS = {
	calm,
	listening: {
		...calm,
		gaze: { x: -0.45, y: -0.1 },
		eyeOpenness: 1.17,
		lean: -0.12,
		tilt: 0.35,
		stretch: 1.05,
		warmth: 1.04,
		speed: 0.78,
	},
	thinking: {
		...calm,
		gaze: { x: 0.75, y: 0.85 },
		eyeOpenness: 0.76,
		wink: -0.27,
		tilt: 0.65,
		lean: -0.21,
		stretch: 0.97,
		warmth: 0.8,
		speed: 0.62,
		embers: 0.08,
		attention: 0.25,
	},
	working: {
		...calm,
		gaze: { x: 0.25, y: -0.75 },
		eyeOpenness: 0.73,
		lean: 0.12,
		stretch: 0.93,
		warmth: 1.32,
		speed: 1.3,
		embers: 0.3,
		attention: 0.35,
	},
	glad: {
		...calm,
		gaze: { x: -0.2, y: 0.25 },
		squint: 0.93,
		stretch: 1.09,
		lean: 0.1,
		warmth: 1.55,
		speed: 1.15,
		embers: 0.6,
		attention: 0.8,
	},
	curious: {
		...calm,
		gaze: { x: -0.65, y: 0.4 },
		eyeOpenness: 1.14,
		wink: 0.38,
		tilt: -0.85,
		lean: 0.29,
		speed: 0.84,
	},
	surprised: {
		...calm,
		eyeOpenness: 1.36,
		stretch: 1.16,
		warmth: 1.45,
		speed: 1.45,
		embers: 0.48,
	},
	sleepy: {
		...calm,
		gaze: { x: -0.3, y: -0.55 },
		eyeOpenness: 0.24,
		tilt: -0.4,
		lean: 0.2,
		stretch: 0.84,
		warmth: 0.55,
		speed: 0.38,
		attention: 0.15,
	},
} as const satisfies Record<string, FlameControls>;

export type FlameMood = keyof typeof MOODS;

const bounded = (n: number | undefined, fallback: number, min = 0, max = 1) =>
	n !== undefined && Number.isFinite(n) ? clamp(n, min, max) : fallback;

export function controlsOf(mood: FlameMood, overrides: Partial<FlameControls>): FlameControls {
	const preset = MOODS[mood];
	return {
		gaze: {
			x: bounded(overrides.gaze?.x, preset.gaze.x, -1),
			y: bounded(overrides.gaze?.y, preset.gaze.y, -1),
		},
		eyeOpenness: bounded(overrides.eyeOpenness, preset.eyeOpenness, 0, 1.4),
		squint: bounded(overrides.squint, preset.squint),
		wink: bounded(overrides.wink, preset.wink, -1),
		tilt: bounded(overrides.tilt, preset.tilt, -1),
		lean: bounded(overrides.lean, preset.lean, -0.4, 0.4),
		stretch: bounded(overrides.stretch, preset.stretch, 0.78, 1.2),
		warmth: bounded(overrides.warmth, preset.warmth, 0, 2),
		speed: bounded(overrides.speed, preset.speed, 0, 2),
		embers: bounded(overrides.embers, preset.embers),
		attention: bounded(overrides.attention, preset.attention),
	};
}
