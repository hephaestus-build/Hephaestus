import { expect, it } from "vitest";

import { createPlay, type Play, type Reaction } from "./play";

const FRAME = 1 / 60;

/** Runs the play for `seconds` and returns every reaction. */
function run(play: Play, seconds: number): Reaction[] {
	return Array.from({ length: Math.round(seconds / FRAME) }, () => play.step(FRAME));
}

it("squashes the body and shuts the eyes while pressed, then throws it up past its height", () => {
	const play = createPlay();
	play.point(0, -0.1, true);
	run(play, 0.5);
	play.press();
	const held = run(play, 1).at(-1);
	expect(held?.pose.stretch).toBeLessThan(0.9);
	expect(held?.open).toBeLessThan(0.35);
	expect(held?.squint).toBeGreaterThan(0.5);
	play.release();
	const after = run(play, 0.4);
	expect(after[0]?.burst).toBeGreaterThan(1);
	expect(after[0]?.burst).toBeLessThanOrEqual(4);
	expect(Math.max(...after.map((reaction) => reaction.pose.stretch))).toBeGreaterThan(1.05);
	const settled = run(play, 3).at(-1);
	expect(settled?.pose.stretch).toBeCloseTo(1.035, 2);
});

it("lets go without a show when the browser takes the press away", () => {
	const play = createPlay();
	play.point(0, -0.1, true);
	play.press();
	run(play, 0.5);
	play.cancel();
	expect(run(play, 1).some((reaction) => reaction.burst > 0)).toBe(false);
});

it("giggles at quick taps and puffs when it gets too hot", () => {
	const play = createPlay();
	play.point(0, -0.1, true);
	const tap = () => {
		play.press();
		run(play, 0.1);
		play.release();
		return run(play, 0.15);
	};
	tap();
	tap();
	expect(tap().at(-1)?.squint).toBe(1);
	const bursts = Array.from({ length: 6 }, () => tap())
		.flat()
		.map((reaction) => reaction.burst);
	expect(Math.max(...bursts)).toBeGreaterThan(1);
	expect(Math.max(...bursts)).toBeLessThanOrEqual(4);
});

it("watches the pointer, and looks away once the reader leaves", () => {
	const play = createPlay();
	play.point(0.5, 0, false);
	const watching = run(play, 0.5).at(-1);
	expect(watching?.attention).toBeGreaterThan(0.95);
	expect(watching?.look.x).toBeGreaterThan(0.8);
	play.leave();
	expect(run(play, 3).at(-1)?.attention).toBeLessThan(0.05);
});

it("closes its eyes in happy arcs when it is stroked", () => {
	const play = createPlay();
	let x = -0.05;
	const stroked = Array.from({ length: 120 }, () => {
		x += 0.004;
		play.point(x, -0.1, true);
		return play.step(FRAME);
	}).at(-1);
	expect(stroked?.squint).toBeGreaterThan(0.8);
});

it("answers a quick center tap with a rebound and one spark, keeping the two tips", () => {
	const play = createPlay();
	play.press();
	play.release();
	const tap = run(play, 1.5);
	expect(tap[1]?.pose.stretch).toBeLessThan(0.96);
	expect(tap.filter((r) => r.burst > 0)).toHaveLength(1);
	expect(Math.max(...tap.map((r) => r.burst))).toBe(1);
	expect(Math.max(...tap.map((r) => r.flare))).toBe(0);
	expect(Math.max(...tap.map((r) => r.pose.stretch))).toBeGreaterThan(1.06);
});

it("keeps its eyes on a distant pointer that stands still, and leans only to a near one", () => {
	const play = createPlay();
	play.point(-4, 3, false);
	const far = run(play, 20).at(-1);
	expect(far?.attention).toBeGreaterThan(0.95);
	expect(far?.look.x).toBeCloseTo(-0.8);
	expect(far?.look.y).toBeCloseTo(0.6);
	expect(far?.pose.lean).toBeCloseTo(0);
});

it("leans to a near pointer, and no stale swipe blows it aside", () => {
	const play = createPlay();
	play.point(-0.2, 0, true);
	const close = run(play, 0.3).at(-1);
	expect(close?.look.x).toBeLessThan(-0.7);
	expect(close?.pose.lean).toBeLessThan(-0.11);
	play.leave();
	play.point(0.2, 0, true);
	expect(run(play, 0.15).some((r) => r.burst > 0)).toBe(false);
	play.point(-0.18, 0, true);
	const gust = run(play, 0.15);
	expect(gust.find((r) => r.burst > 0)?.wind).toBeLessThan(0);
});

it("pulls toward the hand during a hold, then springs back", () => {
	const play = createPlay();
	play.point(0, 0, true);
	play.press();
	run(play, 0.2);
	play.point(0.24, 0.04, true);
	const held = run(play, 1.3);
	expect(held.at(-1)?.pose.lean).toBeGreaterThan(0.25);
	expect(held.at(-1)?.charge).toBeGreaterThan(0.9);
	expect(held.some((r) => r.burst > 0)).toBe(false);
	play.release();
	const released = run(play, 1.8);
	expect(released[0]?.fork).toBe(true);
	expect(Math.max(...released.map((r) => r.flare))).toBeGreaterThan(0.7);
	expect(released.at(-1)?.flare).toBe(0);
	expect(released[0]?.burst).toBe(4);
	expect(released.some((r) => r.pose.lean < 0)).toBe(true);
});
