import { HEIGHTS, SAMPLES, TOP } from "./form";
import { WISP_ROW } from "./movement";

/**
 * How the whole body stands: squashed or stretched over its planted foot, and bent to one side. The
 * movement gives the gas its life; the pose gives the character its acting.
 */
export interface Pose {
	/** Height over the resting height. Below 1 the body squashes and grows wider, above 1 it stretches. */
	stretch: number;
	/** How far the body bends to the reader's right at the height of the tip. The foot stays. */
	lean: number;
}

export const REST_POSE = { stretch: 1, lean: 0 } as const satisfies Pose;

/** The height that `lean` names. The bend grows faster than the height, so the foot stays planted. */
const BEND_HEIGHT = 2.8;

/** How far the pose moves the body at the height `y` sideways. */
export const bendAt = (y: number, pose: Pose) => pose.lean * Math.max(0, y / BEND_HEIGHT) ** 1.6;

/** The body keeps its volume: what it loses in height it gains in width. */
export const widthScale = (pose: Pose) => 1 / Math.sqrt(pose.stretch);

/**
 * Puts the body in `pose`. `profile` is the outline that the movement wrote. `scratch` has the same
 * length and keeps the unposed outline while the posed one is written.
 */
export function applyPose(profile: Float32Array, pose: Pose, scratch: Float32Array): void {
	if (pose.stretch === 1 && pose.lean === 0) {
		return;
	}
	scratch.set(profile);
	const wide = widthScale(pose);
	for (const [i, y] of HEIGHTS.entries()) {
		// What stands at `y` now stood at `y / stretch` at rest.
		const position = Math.min((y / pose.stretch / TOP) * (SAMPLES - 1), SAMPLES - 1.001);
		const low = Math.floor(position);
		const t = position - low;
		const shift = bendAt(y, pose);
		for (let row = 0; row < WISP_ROW; row += 1) {
			for (let k = 0; k < 4; k += 1) {
				const a = scratch[(row * SAMPLES + low) * 4 + k] ?? 0;
				const b = scratch[(row * SAMPLES + low + 1) * 4 + k] ?? 0;
				let value = a + (b - a) * t;
				// Geometry rows: x, z, half width, depth. Tone rows keep their values.
				if (row % 2 === 0 && k === 0) {
					value += shift;
				} else if (row % 2 === 0 && k === 2 && value > 0) {
					value *= wide;
				}
				profile[(row * SAMPLES + i) * 4 + k] = value;
			}
		}
	}
}
