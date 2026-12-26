import { HEIGHTS, SAMPLES } from "./form";
import { clamp, mix, hash, smooth } from "./math";
import { tipOf, WISP_ROW } from "./movement";

/**
 * Embers that leave the tips of the flame and rise. They climb with the gas, drift a little, cool from
 * gold to red and go out. Their places are in the world of the figure, so the drawing puts them where
 * the flame is.
 */

export const MOST_EMBERS = 96;
/** Per ember: x, y, z, size, heat, and velocity in three dimensions and curl. */
export const EMBER_FLOATS = 9;
/** How many embers leave the flame in one second at full strength. */
const RATE = 11;
const LIFE = 2.6;

interface Ember {
	x: number;
	y: number;
	z: number;
	rise: number;
	side: number;
	depth: number;
	age: number;
	life: number;
	size: number;
	seed: number;
}

/** The largest ember shares the body's distance field. It starts inside a tip.
 * After the neck closes, it rises independently of the pose of the body.
 */
export interface Wisp {
	row: number;
	x: number;
	y: number;
	z: number;
	age: number;
	seed: number;
	vx: number;
	vz: number;
}

const WISP_LIFE = 1.16;

/** The simulation follows the previous frame. The drawing closes the last
 * frame of distance to the current tip while the two surfaces still touch.
 */
function followTip(profile: Float32Array, wisp: Wisp, weight: number) {
	const tip = tipOf(profile, wisp.row);
	if (tip < 0 || weight <= 0) {
		return wisp;
	}
	const o = (wisp.row * 2 * SAMPLES + tip) * 4;
	return {
		x: mix(wisp.x, profile[o] ?? wisp.x, weight),
		z: mix(wisp.z, profile[o + 1] ?? wisp.z, weight),
		y: mix(wisp.y, (HEIGHTS[tip] ?? 0) - 0.25 + 1.08 * wisp.age, weight),
	};
}

export function shapeWisp(profile: Float32Array, wisp: Wisp) {
	const { age, seed } = wisp;
	const cool = smooth((age - 0.34) / (WISP_LIFE - 0.34));
	const size = smooth(age / 0.15) * (1 - cool) * smooth((4.29 - wisp.y) / 0.5);
	const height = 0.018 + (0.36 + 0.09 * hash(seed)) * size;
	const { x: x0, y: y0, z: z0 } = followTip(profile, wisp, 1 - smooth((age - 0.13) / 0.13));
	const curl = 0.12 * Math.sin(seed + 5 * age);
	for (const [i, y] of HEIGHTS.entries()) {
		const t = (y - y0) / height;
		const u = clamp(t);
		// A rounded base narrows to a sharp, curling tip. The negative extension
		// keeps a ray outside the surface above and below the visible rings.
		const extension = t < 0 ? t * height : (1 - t) * height * 0.58;
		const radius = t < 0 || t > 1 ? extension : size * 0.253 * Math.sqrt(u) * (1 - u) ** 1.24;
		const x = x0 + size * u * (curl * u + 0.065 * Math.sin(u * 5 + seed + age * 6));
		const z = z0 + size * u * 0.07 * Math.cos(seed + age * 4 + u * 3);
		profile.set([x, z, radius, 0.87], (WISP_ROW * SAMPLES + i) * 4);
		profile.set([1.24 + 1.55 * u - 0.7 * cool, 0.23 * size], ((WISP_ROW + 1) * SAMPLES + i) * 4);
	}
	// The rounded root is smaller than a few rings. The shader closes it analytically.
	return { bottom: y0, radius: 0.073 * size };
}

export interface Embers {
	/** Moves the embers on, and lets new ones leave the tips that `profile` describes. */
	step: (seconds: number, profile: Float32Array, strength: number) => void;
	/** Sparks leave the moving tips over the rebound. The camera yaw is in radians. */
	burst: (count: number, wind: number, yaw: number, source: number) => void;
	/** What the drawing reads: `count` embers of `EMBER_FLOATS` numbers each. */
	points: Float32Array;
	readonly wisp: Wisp | undefined;
	count: () => number;
}

export function createEmbers(): Embers {
	const embers: Ember[] = [];
	const points = new Float32Array(MOST_EMBERS * EMBER_FLOATS);
	let owed = 0;
	let born = 0;
	let pending = 0;
	let windX = 0;
	let windZ = 0;
	let remaining = 0;
	let wisp: Wisp | undefined;
	let liftIn = Number.POSITIVE_INFINITY;
	let fuel = 0;
	let source = 0;
	let interval = 1.35;

	const lift = (profile: Float32Array, row: number) => {
		const tip = tipOf(profile, row);
		if (tip < 1) {
			return;
		}
		const i = Math.max(0, tip - 1);
		const o = (row * 2 * SAMPLES + i) * 4;
		const seed = hash(born + 1.17) * 6.28;
		wisp = {
			row,
			x: profile[o] ?? 0,
			y: (HEIGHTS[tip] ?? 0) - 0.27,
			z: profile[o + 1] ?? 0,
			age: 0,
			seed,
			vx: (row === 2 ? 0.87 : 0.14 * Math.sin(seed)) + (liftIn <= 0 ? windX * 0.065 : 0),
			vz: 0.18 * Math.cos(seed) + (liftIn <= 0 ? windZ * 0.065 : 0),
		};
	};

	const leave = (profile: Float32Array, kick = 0) => {
		born += 1;
		const pick = (k: number) => hash(born * 7.31 + k * 1.93);
		// Most leave the body. The second tongue gives one in four.
		const row = kick && tipOf(profile, source) > 0 ? source : Number(pick(1) < 0.25);
		const tip = tipOf(profile, row);
		if (tip < 0) {
			return;
		}
		const i = Math.max(0, tip - Math.round(SAMPLES * (0.01 + 0.07 * pick(2))));
		const o = (row * 2 * SAMPLES + i) * 4;
		const width = profile[o + 2] ?? 0;
		const depth = width * Math.max(profile[o + 3] ?? 0, 0.3);
		const life = kick ? 0.62 + 0.76 * pick(3) : LIFE * (0.6 + 0.6 * pick(3));
		// The larger flakes separate from the plume in a fan. Fine coals drift upward.
		const angle = pick(6) * Math.PI * 2;
		const spread = (0.2 + 0.8 * pick(10)) * (0.55 + kick * 2.45);
		embers.push({
			x: (profile[o] ?? 0) + Math.cos(angle) * width * 0.9,
			y: HEIGHTS[i] ?? 0,
			z: (profile[o + 1] ?? 0) + Math.sin(angle) * depth * 0.9,
			rise: 0.52 + 0.52 * pick(5) + kick * (0.68 + 2.7 * pick(11)),
			side: Math.cos(angle) * spread + kick * windX,
			depth: Math.sin(angle) * spread + kick * windZ,
			age: 0,
			life,
			size: (0.016 + 0.036 * pick(7) ** 2.3) * (1 + kick * 0.2),
			seed: pick(8) * 40,
		});
	};

	return {
		points,
		get wisp() {
			return wisp;
		},
		count: () => embers.length,
		burst(count, direction, yaw, tip) {
			source = tip;
			pending = Math.min(count + pending, MOST_EMBERS);
			// Project the screen-space gesture onto the two horizontal world axes.
			windX = 2.4 * direction * Math.cos(yaw);
			windZ = 2.4 * direction * Math.sin(yaw);
			remaining = 0.21;
			// Follow the crest after the shoulder has risen, even on a short tap.
			liftIn = 0.17 + 0.09 * hash(born + 7);
		},
		step(seconds, profile, strength) {
			fuel += seconds * clamp(strength);
			liftIn -= seconds;
			if (wisp) {
				wisp.age += seconds;
				const drag = Math.exp(-Math.max(0, wisp.age - 0.2) * 2);
				wisp.y += (0.98 + wisp.age * 0.45) * seconds;
				wisp.x += (wisp.vx * drag + 0.29 * Math.sin(wisp.seed + 6 * wisp.age)) * seconds;
				wisp.z += wisp.vz * drag * seconds;
				// Move the launch point with the neck. Otherwise a bending flame
				// sends the drop back toward the place where it started growing.
				if (wisp.age < 0.24) {
					const follow = 1 - Math.exp(-seconds * 54 * (1 - smooth((wisp.age - 0.12) / 0.12)));
					Object.assign(wisp, followTip(profile, wisp, follow));
				}
				if (wisp.age >= WISP_LIFE || wisp.y > 4.32) {
					wisp = undefined;
				}
			}
			if (liftIn <= 0 || fuel >= interval) {
				if (!wisp) {
					const row = liftIn <= 0 && tipOf(profile, source) > 0 ? source : born % 2;
					lift(profile, row);
				}
				liftIn = Number.POSITIVE_INFINITY;
				fuel = 0;
				interval = 1.04 + 0.82 * hash(born + 6.6);
			}
			if (pending > 0) {
				const amount = Math.min(pending, Math.round((pending * seconds) / remaining));
				remaining -= seconds;
				pending -= amount;
				// Rapid taps displace the oldest sparks first.
				embers.splice(0, Math.max(0, embers.length + amount - MOST_EMBERS));
				for (let i = 0; i < amount; i += 1) {
					leave(profile, 1);
				}
			}
			for (const ember of embers) {
				ember.age += seconds;
			}
			for (let i = embers.length - 1; i >= 0; i -= 1) {
				if ((embers[i]?.age ?? 0) >= (embers[i]?.life ?? 0)) {
					embers.splice(i, 1);
				}
			}
			owed += RATE * clamp(strength) * seconds;
			while (owed >= 1) {
				owed -= 1;
				if (embers.length < MOST_EMBERS) {
					leave(profile);
				}
			}
			for (const [i, ember] of embers.entries()) {
				const { age } = ember;
				const progress = age / ember.life;
				const flicker = 0.92 + 0.08 * Math.sin(ember.seed * 3 + age * 19);
				const heat = smooth(age / 0.055) * (1 - smooth((progress - 0.2) / 0.8)) * flicker;
				// Air drag takes the kick out of the spark. Buoyancy keeps it rising.
				const drag = Math.exp(-age * 2.25);
				const vx = ember.side * drag + 0.19 * Math.sin(ember.seed + age * 4);
				const vz = ember.depth * drag + 0.14 * Math.cos(ember.seed + age * 3);
				const vy = 0.68 + (ember.rise - 0.68) * drag;
				ember.x += vx * seconds;
				ember.y += vy * seconds;
				ember.z += vz * seconds;
				const offset = i * EMBER_FLOATS;
				points[offset] = ember.x;
				points[offset + 1] = ember.y;
				points[offset + 2] = ember.z;
				points[offset + 3] = ember.size * (1 - 0.42 * progress);
				points[offset + 4] = heat;
				points[offset + 5] = vx;
				points[offset + 6] = vy;
				points[offset + 7] = vz;
				points[offset + 8] = Math.sin(ember.seed + age * 5);
			}
		},
	};
}
