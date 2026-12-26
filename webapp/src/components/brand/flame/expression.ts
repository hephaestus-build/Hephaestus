import { clamp, mix, smooth } from "./math";
import { type FlameControls, MOODS } from "./moods";
import type { Reaction } from "./play";

// Exact step of a critically damped spring. A new target preserves velocity,
// so a second expression can interrupt the first without a visible stop.
export function spring(initial: number, rate: number) {
	let value = initial;
	let velocity = 0;
	return (target: number, seconds: number) => {
		const offset = value - target;
		const change = (velocity + rate * offset) * seconds;
		const decay = Math.exp(-rate * seconds);
		velocity = (velocity - rate * change) * decay;
		value = target + (offset + change) * decay;
		return value;
	};
}

/** The gaze leads, the eyelids follow, then the body settles and the heat catches up. */
export function createExpression(start: FlameControls = MOODS.calm) {
	const x = spring(start.gaze.x, 33);
	const y = spring(start.gaze.y, 33);
	const open = spring(start.eyeOpenness, 26);
	const squint = spring(start.squint, 23);
	const wink = spring(start.wink, 24);
	const tilt = spring(start.tilt, 15);
	const lean = spring(start.lean, 10);
	const stretch = spring(start.stretch, 14);
	const warmth = spring(start.warmth, 5);
	const speed = spring(start.speed, 4);
	const embers = spring(start.embers, 8);
	const attention = spring(start.attention, 12);
	return (target: FlameControls, seconds: number, play?: Reaction): FlameControls => {
		const interest = attention(target.attention, seconds);
		const follow = (play?.attention ?? 0) * interest;
		const look = play?.look ?? target.gaze;
		return {
			gaze: {
				x: x(mix(target.gaze.x, look.x, follow), seconds),
				y: y(mix(target.gaze.y, look.y, follow), seconds),
			},
			eyeOpenness: open(target.eyeOpenness * (play?.open ?? 1), seconds),
			squint: squint(Math.max(target.squint, play?.squint ?? 0), seconds),
			wink: wink(target.wink, seconds),
			tilt: tilt(clamp(target.tilt + follow * look.x * 0.46, -1, 1), seconds),
			// A press or a gust already has momentum. Keep it out of the mood springs.
			lean: clamp(lean(target.lean, seconds) + (play?.pose.lean ?? 0), -0.4, 0.4),
			stretch: clamp(stretch(target.stretch, seconds) * (play?.pose.stretch ?? 1), 0.78, 1.2),
			warmth: warmth(target.warmth + (play?.warmth ?? 0), seconds),
			speed: speed(target.speed, seconds),
			embers: embers(clamp(target.embers + (play?.embers ?? 0)), seconds),
			attention: interest,
		};
	};
}

/** Close quickly, hold for a beat, then open more slowly. */
export function blinkAt(elapsed: number) {
	return 1 - smooth(elapsed / 0.065) + smooth((elapsed - 0.085) / 0.115);
}
