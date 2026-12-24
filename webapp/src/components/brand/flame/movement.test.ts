import { expect, it } from "vitest";

import { SAMPLES } from "./form";
import { createMovement, createProfile } from "./movement";

function outlineAfter(seconds: number) {
	const movement = createMovement();
	for (let i = 0; i < seconds * 60; i += 1) {
		movement.step(1 / 60);
	}
	const profile = createProfile();
	movement.shape(profile);
	return profile;
}

it("moves the tip and keeps the foot in its place", () => {
	const [now, later] = [outlineAfter(2), outlineAfter(5)];
	const change = Array.from(now, (value, i) => Math.abs(value - Number(later[i])));
	const foot = 4 * Math.round(SAMPLES * 0.1);
	expect(Math.max(...change.slice(0, foot))).toBeLessThan(0.001);
	expect(Math.max(...change.slice(foot, 4 * SAMPLES))).toBeGreaterThan(0.01);
});

it("gives every height a real number for ten minutes", () => {
	const movement = createMovement();
	const profile = createProfile();
	for (let second = 0; second < 600; second += 1) {
		for (let i = 0; i < 60; i += 1) {
			movement.step(1 / 60);
		}
		movement.shape(profile);
		expect(profile.every(Number.isFinite)).toBe(true);
	}
});
