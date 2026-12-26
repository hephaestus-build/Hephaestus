import { clamp, drift, hash, mix, smooth } from "./math";
import type { Pose } from "./pose";

/**
 * How the flame answers a reader who plays with it. The eyes lead and the body follows. A press
 * squashes the body and squeezes the eyes shut, the release throws it up past its height, and springs
 * let it settle. Nothing here knows the page: the flame feeds it the pointer and reads a reaction.
 */

export interface Reaction {
	/** Where the eyes look to see the pointer, from -1 to 1 on each axis. */
	look: { x: number; y: number };
	/** How much the eyes take `look` instead of the gaze of the mood, from 0 to 1. */
	attention: number;
	/** Multiplier on how far the eyes open. */
	open: number;
	/** From 0, round eyes, to 1, happy arcs. */
	squint: number;
	/** Added to the warmth of the mood. */
	warmth: number;
	/** Added to the ember rate of the mood. */
	embers: number;
	/** Number of sparks in a new burst. */
	burst: number;
	/** Heat under the pointer, stored energy, and light from the release. */
	touch: number;
	/** Degrees of turn toward the pointer after the eyes move. */
	turn: number;
	charge: number;
	flare: number;
	/** A deep press or a pull on the right can raise a third tip. */
	fork: boolean;
	/** Sideways push for the sparks, from -1 to 1. */
	wind: number;
	pose: Pose;
}

export interface Play {
	/**
	 * The pointer moved. `x` and `y` give its place from the eyes in widths of the square, `y` up.
	 * `over` says whether it is on the body.
	 */
	point: (x: number, y: number, over: boolean, position?: { x: number; y: number }) => void;
	/** The pointer left the page. */
	leave: () => void;
	/** A press on the body. */
	press: () => void;
	release: () => void;
	/** The browser took the press away, for example to scroll. The flame lets go without a show. */
	cancel: () => void;
	step: (seconds: number) => Reaction;
}

/** Seconds without a move until the flame stops watching the pointer and looks round by itself. */
const BORED = 6;
/** Seconds without a move until the eyes grow heavy. */
const DROWSY = 40;
/** A press this long gives the largest flare. */
const FULL_CHARGE = 1.25;
/** Taps this close together tickle. */
const TICKLE = { taps: 3, within: 1.4 } as const;
/** Each tap heats the flame by this much, and the heat goes in this much per second. At 1 it puffs. */
const HEAT = { tap: 0.2, cool: 0.22 } as const;
/** A pointer this fast across the body, in widths of the square per second, blows it aside. */
const GUST = 3.2;
/** A pointer this slow on the body strokes it. */
const STROKE = { slowest: 0.06, fastest: 1.6 } as const;

interface Spring {
	value: number;
	speed: number;
}

/** A damped spring: the stiffness says how fast it gets there, the damping how often it overshoots. */
function spring(state: Spring, goal: number, stiffness: number, damping: number, seconds: number) {
	state.speed += ((goal - state.value) * stiffness - state.speed * damping) * seconds;
	state.value += state.speed * seconds;
}

/** 1 at `start`, then 0 after `length` seconds. */
const fading = (clock: number, start: number, length: number) =>
	clock < start || clock > start + length ? 0 : 1 - (clock - start) / length;

export function createPlay(): Play {
	let clock = 0;
	const pointer = { x: 0, y: 0, over: false, seen: Number.NEGATIVE_INFINITY };
	let previous = { x: 0, y: 0 };
	let travelled = 0;
	let across = 0;
	let sweep = 0;
	let pace = 0;
	let pressed: { start: number; x: number; y: number } | undefined;
	let released = false;
	let power = 0;
	let fork = 0;
	let variation = 0;
	let flare = 0;
	let wind = 0;
	let touch = 0;
	let turn = 0;
	let taps: number[] = [];
	let stroke = 0;
	let heat = 0;
	let presence = 0;
	let glance = { x: 0, y: 0, next: 0 };
	let burst = 0;
	/** When each short act began. */
	const acts = { hello: -9, flare: -9, giggle: -9, phew: -9, gust: -9 };
	const stretch: Spring = { value: 1, speed: 0 };
	const lean: Spring = { value: 0, speed: 0 };

	const ignite = (duration: number) => {
		power = smooth(duration / FULL_CHARGE);
		variation = hash(clock * 41.3);
		// Leave room for the original two tips to answer a pull to the left.
		const pull = previous.x - (pressed?.x ?? previous.x);
		fork = Math.max(
			smooth((power - 0.08) / 0.87) * smooth((pull + 0.15) / 0.15),
			smooth((pull - 0.055) / 0.18),
		);
		acts.flare = clock;
		// Release the bend in the opposite direction. A straight tap goes straight up.
		wind = clamp(sweep * 0.32 - lean.value * 2.3, -1, 1);
		lean.speed = 0.48 * lean.speed + wind * 4.2;
		stretch.speed = 0.24 * stretch.speed + 2.68 + 0.32 * variation + 0.96 * power;
		burst += 1 + Math.round(3 * power);
		taps = [...taps.filter((tap) => clock - tap < 4), clock];
		if (taps.filter((tap) => clock - tap < TICKLE.within).length >= TICKLE.taps) {
			acts.giggle = clock;
		}
		heat += HEAT.tap;
		if (heat >= 1) {
			// Too much: one big puff, then the flame closes its eyes and cools down.
			heat = 0;
			taps = [];
			burst = 4;
			power = 1;
			acts.phew = clock;
			stretch.speed += 0.6;
		}
	};

	const feelWind = (seconds: number) => {
		const speed = travelled / Math.max(seconds, 1e-3);
		pace = mix(pace, speed, 1 - Math.exp(-seconds * 16));
		// Filter the velocity to limit the effect of noisy events.
		sweep = mix(
			sweep,
			clamp(across / Math.max(seconds, 1e-3), -12, 12),
			1 - Math.exp(-seconds * 25),
		);
		if (
			!pressed &&
			clock - acts.flare > 0.3 &&
			Math.abs(sweep) > GUST &&
			clock - acts.gust > 0.48
		) {
			acts.gust = clock;
			wind = Math.sign(sweep);
			lean.speed += wind * 4.2;
			burst += 6;
		}
		travelled = 0;
		across = 0;
	};

	return {
		point(x, y, over, screen) {
			const position = screen ?? { x, y };
			const near = Math.hypot(x, y) < 0.85;
			const fresh = clock - pointer.seen < 0.16;
			if (
				near &&
				(clock - pointer.seen > BORED || Math.hypot(pointer.x, pointer.y) >= 0.85) &&
				!pressed &&
				clock - acts.hello > 1
			) {
				acts.hello = clock;
				stretch.speed += 0.85;
			}
			// Measure the hand in the fixed frame. The eyes themselves move.
			const moved = Math.hypot(position.x - previous.x, position.y - previous.y);
			if (fresh && moved < 0.75 && (pressed || over || pointer.over)) {
				travelled += moved;
				across += position.x - previous.x;
			}
			previous = position;
			Object.assign(pointer, { x, y, over, seen: clock });
		},
		leave() {
			pointer.over = false;
			pointer.seen = Number.NEGATIVE_INFINITY;
			travelled = 0;
			across = 0;
			sweep = 0;
			pace = 0;
		},
		press() {
			pressed = { start: clock, ...previous };
			released = false;
			stretch.speed = Math.min(0.35 * stretch.speed, 0) - 1.8;
			stroke = 0;
			travelled = 0;
			across = 0;
			sweep = 0;
			pace = 0;
		},
		release() {
			released = true;
		},
		cancel() {
			pressed = undefined;
			released = false;
		},
		step(seconds) {
			clock += seconds;
			feelWind(seconds);
			// A mouse down and up can arrive between two frames. Keep the anticipation visible.
			if (released && pressed && clock - pressed.start >= 0.08) {
				ignite(clock - pressed.start);
				pressed = undefined;
				released = false;
			}
			heat = Math.max(0, heat - HEAT.cool * seconds);

			const idle = clock - pointer.seen;
			const range = 1 - smooth((Math.hypot(pointer.x, pointer.y) - 0.54) / 0.54);
			const nearby = idle < BORED ? range : 0;
			const interest = pressed ? 1 : nearby;
			presence = mix(presence, interest, 1 - Math.exp(-seconds * (interest > presence ? 32 : 9)));
			touch = mix(
				touch,
				(pointer.over && idle < BORED) || pressed ? 1 : 0,
				1 - Math.exp(-seconds * 16),
			);
			if (clock > glance.next) {
				// Alone, the flame looks round now and then.
				const seed = Math.floor(clock * 10);
				glance = {
					x: (hash(seed) - 0.5) * 1.2,
					y: (hash(seed + 5) - 0.4) * 0.8,
					next: clock + 2.5 + 3 * hash(seed + 9),
				};
			}
			const toward = { x: Math.tanh(pointer.x * 5.6), y: Math.tanh(pointer.y * 5.2) };
			const idleLook = idle > BORED * 1.5 && Number.isFinite(pointer.seen) ? 0.6 * range : 0;
			const look = idleLook > 0 ? glance : toward;

			turn = mix(turn, 11 * toward.x * presence, 1 - Math.exp(-seconds * 8));
			let open = 1;
			let squint = 0;
			let warmth = 0;
			let embers = 0;
			let stretchGoal = 1;
			// The body turns a little after the eyes.
			let leanGoal = 0.2 * look.x * presence;
			const charge = pressed ? smooth((clock - pressed.start) / FULL_CHARGE) : 0;
			if (pressed) {
				const pull = clamp(previous.x - pressed.x, -0.3, 0.3);
				stretchGoal = 0.865 - 0.04 * charge + clamp(previous.y - pressed.y, -0.04, 0.22) * 0.65;
				open = 0.24;
				squint = 0.9;
				warmth += 0.24 * charge;
				embers += 0.26 * charge;
				leanGoal = 1.55 * pull + 0.016 * drift(clock * 7, 12) * charge;
				stretchGoal += 0.012 * drift(clock * 5, 23) * charge;
			} else if (pointer.over && idle < BORED) {
				stretchGoal = 1.035 + 0.055 * Math.max(0, toward.y) * presence;
				open *= 1.1;
				warmth += 0.1;
				embers += 0.035;
			}

			const stroking =
				pointer.over &&
				!pressed &&
				clock - acts.gust > 0.35 &&
				idle < 0.075 &&
				pace > STROKE.slowest &&
				pace < STROKE.fastest;
			stroke = clamp(stroke + (stroking ? 1.55 : -0.95) * seconds);
			const pleased = smooth((stroke - 0.15) / 0.6);
			// Stroked, it closes its eyes in happy arcs and leans into the hand.
			squint = Math.max(squint, pleased);
			warmth += 0.34 * pleased;
			embers += 0.23 * pleased;
			leanGoal += 0.16 * pleased * clamp(pointer.x * 4, -1, 1);

			const hello = fading(clock, acts.hello, 0.5);
			open *= 1 + 0.18 * hello;
			const since = clock - acts.flare;
			// The shoulder lifts after the rebound. A second tap can catch the lick on its way down.
			const lift = fork * (1 - smooth((since - 0.24 - 0.06 * variation) / (0.45 + 0.19 * power)));
			flare = mix(flare, lift, 1 - Math.exp(-seconds * (lift > flare ? 9 : 13)));
			if (flare < 0.001) {
				flare = 0;
			}
			if (!pressed && since < 0.25) {
				open = 1.16 + 0.12 * variation + 0.08 * power;
				stretchGoal += 0.034 + 0.012 * power;
			} else if (!pressed) {
				squint = Math.max(
					squint,
					(0.78 + variation * 0.21) *
						smooth((since - 0.24) / 0.13) *
						(1 - smooth((since - 0.39 - 0.13 * variation) / 0.35)),
				);
			}

			if (!pressed) {
				leanGoal *= smooth((since - 0.14) / 0.33);
			}
			const giggle = fading(clock, acts.giggle, 1.3);
			if (giggle > 0) {
				squint = 1;
				warmth += 0.15 * giggle;
				leanGoal += 0.12 * giggle * Math.sin(clock * 21);
				stretchGoal += 0.025 * giggle * Math.sin(clock * 42);
			}
			warmth += 0.16 * heat + 0.14 * flare;
			embers += 0.13 * heat;
			const phew = clock - acts.phew;
			if (phew < 1.6) {
				if (phew > 0.15 && phew < 0.85) {
					open *= 0.1;
				}
				stretchGoal = Math.min(stretchGoal, 0.94);
				warmth -= 0.2 * fading(clock, acts.phew, 1.6);
			}
			const gust = fading(clock, acts.gust, 0.35);
			open *= 1 - 0.6 * gust;
			wind *= Math.exp(-seconds * 3.8);
			if (idle > DROWSY && Number.isFinite(pointer.seen)) {
				open *= mix(1, 0.55, smooth((idle - DROWSY) / 4));
			}

			// Short steps keep the rebound consistent on a slower display.
			const steps = Math.ceil(seconds * 120);
			for (let i = 0; i < steps; i += 1) {
				spring(stretch, stretchGoal, 290, pressed ? 25 : 16, seconds / steps);
				spring(lean, leanGoal, 138, 14, seconds / steps);
			}
			const reaction: Reaction = {
				look,
				attention: Math.max(presence, idleLook),
				open,
				squint,
				warmth,
				embers,
				burst,
				touch,
				turn,
				charge,
				flare,
				fork: fork > 0.7 && since < 0.06,
				wind,
				pose: { stretch: clamp(stretch.value, 0.78, 1.2), lean: clamp(lean.value, -0.4, 0.4) },
			};
			burst = 0;
			return reaction;
		},
	};
}
