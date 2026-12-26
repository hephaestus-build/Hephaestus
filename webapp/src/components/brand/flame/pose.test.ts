import { expect, it } from "vitest";

import { HEIGHTS, SAMPLES, TOP } from "./form";
import { createMovement, createProfile, LIMB_ROWS } from "./movement";
import { applyPose } from "./pose";

/** The largest pose that the play gives. */
const FURTHEST = { stretch: 1.2, lean: 0.4 };

/** The highest height where a limb of the outline has width. */
function tipOf(profile: Float32Array) {
	let tip = 0;
	for (const row of LIMB_ROWS) {
		for (const [i, y] of HEIGHTS.entries()) {
			if ((profile[(row * SAMPLES + i) * 4 + 2] ?? 0) > 0) {
				tip = Math.max(tip, y);
			}
		}
	}
	return tip;
}

it("stretches the tip without cutting it at the top of the outline", () => {
	const movement = createMovement();
	const profile = createProfile();
	const scratch = createProfile();
	// Advance at display speed and sample the outline every tenth of a second.
	for (let sample = 0; sample < 30 * 10; sample += 1) {
		for (let frame = 0; frame < 6; frame += 1) {
			movement.step(1 / 60);
		}
		movement.shape(profile);
		const rest = tipOf(profile);
		applyPose(profile, FURTHEST, scratch);
		const stretched = tipOf(profile);
		expect(stretched).toBeGreaterThan(rest * 1.15);
		expect(stretched).toBeLessThan(TOP);
	}
});

it("keeps the foot in its place and widens the body as it squashes", () => {
	const movement = createMovement();
	movement.step(1 / 60);
	const rest = createProfile();
	movement.shape(rest);
	const squashed = Float32Array.from(rest);
	applyPose(squashed, { stretch: 0.8, lean: 0.4 }, createProfile());
	// The foot row: the bend is zero at the ground.
	expect(squashed[0]).toBeCloseTo(Number(rest[0]), 5);
	const middle = Math.round(SAMPLES * 0.2) * 4;
	const wider = Number(squashed[middle + 2]) / Number(rest[Math.round(middle / 0.8 / 4) * 4 + 2]);
	expect(wider).toBeCloseTo(1 / Math.sqrt(0.8), 1);
});
