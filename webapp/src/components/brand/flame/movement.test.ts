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

it("grows a tapered third tongue from the shoulder and draws it back into the body", () => {
	const movement = createMovement();
	const profile = createProfile();
	const shoulder = 4 * Math.round(SAMPLES * 0.3);
	movement.shape(profile);
	const rest = Float32Array.from(profile);
	movement.shape(profile, 1);
	expect(profile.slice(0, shoulder)).toStrictEqual(rest.slice(0, shoulder));
	const widths = profile.slice(4 * SAMPLES * 4, 5 * SAMPLES * 4).filter((_, i) => i % 4 === 2);
	const tip = [...widths].map((w) => w > 0).lastIndexOf(true);
	expect(tip).toBeGreaterThan(SAMPLES * 0.49);
	expect(widths[tip]).toBeLessThan(0.025);
	expect(profile.every(Number.isFinite)).toBe(true);
	movement.shape(profile, 0);
	expect(profile).toStrictEqual(rest);
});
