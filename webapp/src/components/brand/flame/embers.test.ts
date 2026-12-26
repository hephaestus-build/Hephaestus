import { expect, it } from "vitest";

import { createEmbers, EMBER_FLOATS, shapeWisp } from "./embers";
import { HEIGHTS, SAMPLES } from "./form";
import { createMovement, createProfile, WISP_ROW } from "./movement";

function burn(seconds: number, strength: number) {
	const movement = createMovement();
	const profile = createProfile();
	const embers = createEmbers();
	const heights: number[] = [];
	for (let i = 0; i < seconds * 60; i += 1) {
		movement.step(1 / 60);
		movement.shape(profile);
		embers.step(1 / 60, profile, strength);
		for (let k = 0; k < embers.count(); k += 1) {
			heights.push(embers.points[k * EMBER_FLOATS + 1] ?? 0);
		}
	}
	return { embers, heights };
}

it("gives no embers at a strength of 0", () => {
	expect(burn(5, 0).embers.count()).toBe(0);
});

it("lets embers leave the tips and rise above the flame", () => {
	const { embers, heights } = burn(6, 1);
	expect(embers.count()).toBeGreaterThan(5);
	expect(Math.min(...heights)).toBeGreaterThan(1.5);
	expect(Math.max(...heights)).toBeGreaterThan(Number(HEIGHTS.at(-1)) * 0.8);
	expect(embers.points.every(Number.isFinite)).toBe(true);
});

it("sends a fan of hot sparks with the wind, even after repeated taps", () => {
	const profile = createProfile();
	createMovement().shape(profile);
	const embers = createEmbers();
	for (let i = 0; i < 5; i += 1) {
		embers.burst(36, -1, 0, 0);
		embers.step(0.1, profile, 0);
	}
	embers.burst(36, 1, 0, 0);
	embers.step(0.1, profile, 0);
	const sparks = Array.from({ length: embers.count() }, (_, i) => i * EMBER_FLOATS);
	const hot = sparks.filter((i) => Number(embers.points[i + 4]) > 0.7);
	expect(hot.some((i) => Number(embers.points[i + 5]) > 1)).toBe(true);
	expect(hot.some((i) => Number(embers.points[i + 5]) < -1)).toBe(true);
	expect(embers.points.every(Number.isFinite)).toBe(true);
	embers.step(4, profile, 0);
	expect(embers.count()).toBe(0);
});

function gap(profile: Float32Array, embers: ReturnType<typeof createEmbers>) {
	const { wisp } = embers;
	if (!wisp) {
		throw new Error("Missing free flame");
	}
	shapeWisp(profile, wisp);
	const widths = (row: number) =>
		Array.from(HEIGHTS, (_, i) => profile[(row * SAMPLES + i) * 4 + 2] ?? 0);
	return (
		widths(WISP_ROW).findIndex((w) => w > 0) -
		widths(4)
			.map((w) => w > 0)
			.lastIndexOf(true)
	);
}

it("pinches off a piece of the new tip and lets it rise after the crown recedes", () => {
	const movement = createMovement();
	const profile = createProfile();
	const embers = createEmbers();
	movement.shape(profile, 1);
	embers.burst(1, 0, 0, 2);
	const advance = (frames: number) => {
		for (let i = 0; i < frames; i += 1) {
			embers.step(1 / 60, profile, 0);
		}
	};
	advance(22);
	expect(gap(profile, embers)).toBeLessThan(0);
	advance(18);
	expect(gap(profile, embers)).toBeGreaterThan(1);
	const lifted = Number(embers.wisp?.y);
	movement.shape(profile);
	advance(12);
	expect(embers.wisp?.y).toBeGreaterThan(lifted);
	expect(profile.every(Number.isFinite)).toBe(true);
	advance(60);
	expect(embers.wisp).toBeUndefined();
});

it("carries a moving tip's position into the flight of the free flame", () => {
	const movement = createMovement();
	const profile = createProfile();
	movement.shape(profile);
	const embers = createEmbers();
	embers.burst(1, 0, 0, 0);
	embers.step(0.27, profile, 0);
	const origin = Number(embers.wisp?.x);
	for (let frame = 0; frame < 24; frame += 1) {
		for (let i = 0; i < SAMPLES; i += 1) {
			profile[i * 4] = Number(profile[i * 4]) + 0.022;
		}
		embers.step(1 / 60, profile, 0);
	}
	const travel = Number(embers.wisp?.x) - origin;
	expect(travel).toBeGreaterThan(0.12);
	expect(travel).toBeLessThan(0.48);
});
