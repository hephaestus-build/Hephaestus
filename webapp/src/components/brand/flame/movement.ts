import { body, HEIGHTS, type Limb, SAMPLES, sample, tongue } from "./form";
import { clamp, mix, drift, hash, smooth } from "./math";
import { sweep, type Tip } from "./tips";

/**
 * The calm rise of the flame. Gas leaves the shoulder of a limb and climbs, slowly first, then faster.
 * What stands at a height now left the shoulder a moment ago: a swelling, a neck and a bend are given
 * to the gas at the shoulder and travel up with it. Nothing swings, and the foot and the eyes keep
 * their place.
 */

/** The speed of the gas at the shoulder, and how it grows with the height. */
const SPEED = 0.62;
const GAIN = 1.25;
/** The neck follows its swelling after this time. */
const NECK_LAG = 0.3;
const TEMPO = 0.85 * 1.375;
const SWAY = 0.7475;
/** How much of the second tongue shows between two licks. */
const TONGUE_REST = 0.97;
/** The body leans a little to where it looks. */
export const LEAN = 0.0375;
/** How much taller than its resting form the flame burns. */
export const RISE = 0.09;

/** What the drawing reads: per limb one row of [x, z, half width, depth] and one of [color height, warmth, 0, 0]. */
export const LIMB_ROWS = [0, 2, 4] as const;
// The last pair belongs to the free flame. It moves in the world after the body bends.
export const WISP_ROW = LIMB_ROWS.length * 2;
export const PROFILE_ROWS = WISP_ROW + 2;
export const createProfile = () => new Float32Array(SAMPLES * 4 * PROFILE_ROWS);

interface Puff {
	/** When it leaves the shoulder. The body swells below the shoulder before that. */
	leaves: number;
	strength: number;
}
interface Stream {
	limb: Limb;
	seed: number;
	every: number;
	puffs: Puff[];
	count: number;
	due: number;
	/** How long the limb is now, as a part of its resting length. */
	length: number;
}

const gauss = (distance: number, spread: number) => Math.exp(-((distance / spread) ** 2));
const climbTime = (limb: Limb, y: number) =>
	y <= limb.base ? 0 : Math.log(1 + ((y - limb.base) * GAIN) / SPEED) / GAIN;
const heightAfter = (limb: Limb, time: number) =>
	limb.base + ((Math.exp(GAIN * Math.max(0, time)) - 1) * SPEED) / GAIN;

const PUFF_LEAD = 1.1;
const PUFF_LIFE = 5;
const SHOULDER = 1.42;

const fullness = (time: number, seed: number) =>
	0.6 * drift(time * 1.5, 5 + seed) + 0.4 * drift(time * 2.9, 6 + seed);

const stream = (limb: Limb, seed: number, every: number, due: number): Stream => ({
	limb,
	seed,
	every,
	due,
	puffs: [],
	count: 0,
	length: 1,
});

/** Last ring with a positive radius on this limb, or -1 if it is hidden. */
export function tipOf(profile: Float32Array, row: number) {
	for (let i = SAMPLES - 1; i >= 0; i -= 1) {
		if ((profile[(row * 2 * SAMPLES + i) * 4 + 2] ?? 0) > 0) {
			return i;
		}
	}
	return -1;
}

export interface Movement {
	step: (seconds: number) => void;
	/** Writes the outline of this moment. */
	shape: (profile: Float32Array, flare?: number, tips?: Tip[]) => void;
}

/** A lick rolls out of the right shoulder. Its root stays inside the body.
 * The radius continues below zero beyond each end for the distance field.
 */
function liftCrown(profile: Float32Array, flare: number, clock: number, motion?: Tip) {
	const start = 1.02;
	const height = 0.42 + (1.21 + (motion?.lift ?? 0)) * flare;
	const curl = 0.36 + 0.12 * Math.sin(4 * clock);
	for (const [i, y] of HEIGHTS.entries()) {
		const t = (y - start) / height;
		const u = clamp(t);
		const x =
			0.29 +
			(motion ? sweep(motion.x, u) * flare : 0) +
			flare * (0.22 * smooth(u * 1.65) + curl * smooth((u - 0.59) / 0.45));
		const taper = (1 - t) * (0.88 - 0.5 * u);
		const width = (t < 0 ? t : taper * smooth(t / 0.52)) * (0.48 + 0.52 * flare);
		profile.set(
			[x, 0.015 + 0.13 * u + (motion ? sweep(motion.z, u) * flare : 0), width, 0.85],
			(4 * SAMPLES + i) * 4,
		);
		profile.set([mix(start, 2.79, u), 0.08 * u], (5 * SAMPLES + i) * 4);
		// Make room at the fork. The long tip curls back as the new tongue rises.
		const main = i * 4;
		profile[main] = (profile[main] ?? 0) - 0.22 * flare * smooth((y - 1.53) / 1.06);
	}
}

export function createMovement(): Movement {
	let clock = 20;
	let lick = TONGUE_REST;
	let lickSpeed = 0;
	let licked = Number.NEGATIVE_INFINITY;
	const main = stream(body, 0, 1, clock + 0.4);
	const second = stream(tongue, 40, 2.6, clock + 1.5);

	const release = (s: Stream) => {
		const strength = s === main ? Math.min(0.53 + 0.52 * hash(s.count * 3.3 + 2), 0.72) : 0.6;
		s.puffs = s.puffs.filter((puff) => clock - puff.leaves < PUFF_LIFE);
		s.puffs.push({ leaves: clock + PUFF_LEAD, strength });
		s.count += 1;
		s.due =
			clock + Math.max(0.9, 3.6 * s.every * (0.62 + 0.9 * hash(s.count * 7.7 + s.seed)) * 0.835);
	};

	const shapeLimb = (
		profile: Float32Array,
		s: Stream,
		row: number,
		shown: number,
		motion?: Tip,
	) => {
		const { limb } = s;
		const seed = row * 20;
		const leftAt = (y: number) => clock - climbTime(limb, y);
		const bend = (time: number) =>
			0.1 * drift(time * 0.85, 1 + seed) +
			0.085 * drift(time * 1.75, 2 + seed) +
			0.03 * drift(time * 3.3, 3 + seed);
		const sway = (y: number) => {
			const h = clamp((y - limb.base) / 1.5, 0, 1.35);
			return SWAY * h * bend(leftAt(y)) * (1 + 0.9 * h);
		};

		const puffs = s.puffs.map((puff) => {
			const age = clock - puff.leaves;
			return {
				strength: puff.strength,
				age,
				past: age - NECK_LAG - climbTime(limb, limb.peak),
				swelling: heightAfter(limb, age),
				neck: heightAfter(limb, age - NECK_LAG),
			};
		});

		let carried = 0;
		for (const { swelling, strength, past } of puffs) {
			const near = smooth((swelling - limb.base) / (limb.peak - limb.base));
			carried += 0.22 * strength * near * (past < 0 ? 1 : Math.exp(-past * 2.4));
		}
		const side = sway(limb.end) ** 2;
		const own = Math.max(
			0.45,
			1 - (0.525 * side) / (1 + side) + RISE + carried + 0.1 * fullness(clock - 0.5, 9 + row),
		);
		s.length = row === 0 ? own : mix(0.5, 1, shown) * mix(own, main.length * 1.02, 0.75);
		s.length += motion?.lift ?? 0;
		const crown = SHOULDER + (limb.end - SHOULDER) * s.length;
		const blunt = 0.012 + 0.24 * clamp(1 - shown);

		const swell = (y: number) => {
			const above = smooth((y - limb.base) / 0.8);
			let factor = 1;
			if (row === 0 && y < 2) {
				// Warm gas rises through the body before it reaches the shoulder.
				for (const { age, strength } of puffs) {
					if (age > -PUFF_LEAD && age < 0.5) {
						factor +=
							0.042 *
							strength *
							smooth((y - 0.45) / 0.7) *
							(1 - smooth((y - 1.5) / 0.5)) *
							smooth((age + PUFF_LEAD) / 0.12) *
							gauss(y - (limb.base + age * 1.15), 0.42);
					}
				}
			}
			factor *= 1 + above * (0.085 + 0.05 * clamp(y - limb.base - 0.8)) * fullness(leftAt(y), seed);
			for (const { swelling, neck, strength } of puffs) {
				const wide = swelling - limb.base;
				if (wide > 0 && swelling < 4.4) {
					const push = 0.15 * strength * smooth((wide - 0.1) / 0.8);
					factor *= 1 + above * push * gauss(y - swelling, 0.33 + 0.06 * wide);
				}
				const narrow = neck - limb.base;
				if (narrow > 0 && neck <= 4.2) {
					const pull = 0.17 * strength * smooth((narrow - 0.1) / 0.7);
					factor *= 1 - above * pull * gauss(y - neck, 0.27 + 0.05 * narrow);
				}
			}
			return factor;
		};
		const warmth = (y: number) => {
			let sum = 0;
			for (const { age, strength, swelling } of puffs) {
				const at = age < 0 ? limb.base + age * 1.15 : swelling;
				sum += 0.2 * strength * smooth((age + PUFF_LEAD) / 0.12) * gauss(y - at, 0.3);
			}
			return sum * smooth(y / 0.5);
		};
		/** The height of the resting form that stands at this height now. */
		const resting = (y: number) => (y <= SHOULDER ? y : SHOULDER + (y - SHOULDER) / s.length);

		let tip = 0;
		for (const [i, y] of HEIGHTS.entries()) {
			const b = resting(y);
			const room = row === 0 ? shown * 0.05 * gauss(b - 1.95, 0.42) : 0;
			let width = sample(limb.width, b);
			if (width > 0) {
				width = (width - room) * swell(y);
			}
			if (row === 1 && width > 0) {
				width += 0.13 * smooth((1 - shown) * 1.6);
				// The shorter the second tongue is, the rounder is its end.
				const left = crown - y;
				if (left <= 0) {
					width = left * 0.6;
				} else if (left < blunt) {
					width = Math.min(width, Math.sqrt(left * (2 * blunt - left)));
				}
			}
			if (width > 0) {
				tip = y;
			}
			const travel = clamp((b - 1.55) / (limb.end - 1.55));
			const x =
				sample(limb.x, b) +
				(motion ? sweep(motion.x, travel) : 0) +
				room +
				LEAN * smooth(y / 1.5) +
				sway(y) * (row === 0 ? 1 : 0.85) +
				(row === 0 ? 0 : (1 - shown) * 0.22);
			profile.set(
				[
					x,
					sample(limb.z, b) + (motion ? sweep(motion.z, travel) : 0),
					width,
					sample(limb.depth, b),
				],
				(row * 2 * SAMPLES + i) * 4,
			);
			profile.set([limb.colorHeight(b), warmth(y)], ((row * 2 + 1) * SAMPLES + i) * 4);
		}
		if (row === 0) {
			// The colors follow the tip that is there now.
			for (const [i, y] of HEIGHTS.entries()) {
				if (y > 1.5) {
					const stretched = 1.5 + ((y - 1.5) / Math.max(0.5, tip - 1.5)) * 1.29;
					profile[(SAMPLES + i) * 4] = mix(resting(y), stretched, 0.55);
				}
			}
		}
	};

	return {
		step(seconds) {
			clock += seconds * TEMPO;
			if (clock > main.due) {
				release(main);
			}
			if (clock > second.due) {
				release(second);
				licked = clock + 0.9;
			}
			// The second tongue gathers, licks up once, and comes back.
			const since = clock - licked;
			let goal = TONGUE_REST + 0.04 * drift(clock * 0.5, 31);
			if (since >= 0 && since <= 1.1) {
				goal = TONGUE_REST;
				if (since < 0.2) {
					goal -= 0.05;
				} else if (since < 0.6) {
					goal = 1.05;
				}
			}
			lickSpeed += ((goal - lick) * 190 - lickSpeed * 25) * seconds;
			lick += lickSpeed * seconds;
		},
		shape(profile, flare, tips) {
			const shown = clamp(lick, 0, 1.1);
			shapeLimb(profile, main, 0, shown, tips?.[0]);
			shapeLimb(profile, second, 1, shown, tips?.[1]);
			if (flare !== undefined && flare > 0) {
				liftCrown(profile, flare, clock, tips?.[2]);
			} else {
				profile.fill(0, 4 * SAMPLES * 4, WISP_ROW * SAMPLES * 4);
			}
		},
	};
}
