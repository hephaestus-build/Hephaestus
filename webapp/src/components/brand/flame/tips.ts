import type { Drawing } from "./drawing";
import { spring } from "./expression";
import { clamp, drift, mix, smooth } from "./math";
import type { Reaction } from "./play";

interface Point {
	x: number;
	y: number;
}

/** The shoulder starts the bend, the fine end follows it. Keep both velocities
 * when a new movement of the hand interrupts a release.
 */
function bendAxis(rate: number) {
	const root = spring(0, rate);
	const end = spring(0, rate * 0.63);

	return (seconds: number, sideways: number) => {
		const bend = root(sideways, seconds);
		return { bend, curl: end(bend, seconds) };
	};
}

interface Bend {
	bend: number;
	curl: number;
}

export interface Tip {
	x: Bend;
	z: Bend;
	lift: number;
}

function tongue(rate: number) {
	return { x: bendAxis(rate), z: bendAxis(rate), height: spring(0, rate * 0.75) };
}

/** One draft moves all the tips. Each tip also feels the hand in proportion
 * to its own distance from the pointer. Neither the face nor the foot moves here.
 */
export function createTips(seed: number) {
	const tongues = [tongue(23), tongue(29), tongue(34)];
	let time = 0;
	let source = 0;
	let impulse = 0;
	return (
		seconds: number,
		speed: number,
		pointer: Point,
		tip: Drawing["tip"],
		yaw: number,
		reaction?: Reaction,
	) => {
		time += seconds * speed;
		const air = smooth(time / 0.8);
		const gust = drift(time * 1.7, seed);
		const distances = tongues.map((_, i) => {
			const end = i === 2 && (reaction?.flare ?? 0) < 0.55 ? undefined : tip(i);
			const dx = pointer.x - (end?.x ?? pointer.x);
			const dy = (end?.y ?? pointer.y) - pointer.y;
			const distance = end ? Math.hypot(dx, dy) : 2;
			// A tap below both tips should still favor the side of the hand.
			return { dx, dy, distance, score: end ? Math.hypot(dx, 0.45 * dy) : Infinity };
		});
		if (reaction && reaction.burst > 0) {
			let nearest = 0;
			for (const [i, point] of distances.entries()) {
				if (point.score < (distances[nearest]?.score ?? Infinity)) {
					nearest = i;
				}
			}
			source = reaction.fork ? 2 : nearest;
			impulse = 1;
		}
		const motion = tongues.map((step, i) => {
			const point = distances[i];
			const reach = (reaction?.attention ?? 0) * (1 - smooth((point?.distance ?? 2) / 0.37));
			const local = drift(time * (3.4 + i * 0.6), seed + i + 2);
			const flutter = drift(time * 6.7, seed + i + 8);
			const response = i === source ? 1 : 0.32;
			const wind = (reaction?.wind ?? 0) * response;
			const pull = reach * Math.tanh((point?.dx ?? 0) * 9);
			const hand = 0.27 * pull + 0.23 * wind;
			const draft = air * (0.055 * gust + 0.071 * local + 0.026 * flutter);
			const up =
				reach * clamp((point?.dy ?? 0) * 0.75, -0.1, 0.14) +
				impulse * response * 0.18 +
				air * (0.052 * local + 0.036 * flutter);
			// Keep the breeze in world space and the pull in the plane of the screen.
			return {
				x: step.x(seconds, draft + hand * Math.cos(yaw)),
				z: step.z(seconds, hand * Math.sin(yaw)),
				lift: step.height(up, seconds),
			};
		});
		impulse *= Math.exp(-seconds * 5.6);
		return { motion, source };
	};
}

/** The last third of a tip can still move in the old direction while the base turns. */
export function sweep(tip: Bend, u: number) {
	return u * u * mix(tip.bend, tip.curl, smooth((u - 0.56) / 0.44));
}
