import { expect, it } from "vitest";

import { blinkAt, createExpression } from "./expression";
import { MOODS } from "./moods";

it("moves the gaze before the body, even when a mood change is interrupted", () => {
	const step = createExpression();
	const target = MOODS.curious;
	const moving = step(target, 0.06);
	expect(moving.gaze.x / target.gaze.x).toBeGreaterThan(0.5);
	expect(moving.lean / target.lean).toBeLessThan(0.2);
	// The eyes have momentum when the target reverses. They brake before moving back.
	const interrupted = step(MOODS.thinking, 0.001);
	expect(interrupted.gaze.x).toBeLessThan(moving.gaze.x);
	const settled = step(MOODS.thinking, 3);
	expect(settled.gaze.x).toBeCloseTo(MOODS.thinking.gaze.x);
	expect(settled.tilt).toBeCloseTo(MOODS.thinking.tilt);
	expect(settled.wink).toBeCloseTo(MOODS.thinking.wink);
});

function expressionAfter100ms(fps: number) {
	const step = createExpression(MOODS.sleepy);
	let shown = step(MOODS.glad, 0);
	for (let i = 0; i < fps / 10; i += 1) {
		shown = step(MOODS.glad, 1 / fps);
	}
	return shown;
}

it("reaches the same expression at 30 and 120 frames per second", () => {
	const slow = expressionAfter100ms(30);
	const fast = expressionAfter100ms(120);
	expect(slow.squint).toBeGreaterThan(0);
	expect(slow.squint).toBeLessThan(MOODS.glad.squint);
	expect(slow.squint).toBeCloseTo(fast.squint, 8);
	expect(slow.stretch).toBeCloseTo(fast.stretch, 8);
	expect(slow.warmth).toBeCloseTo(fast.warmth, 8);
});

it("closes faster than it opens and holds the blink briefly", () => {
	expect(blinkAt(-1)).toBe(1);
	expect(blinkAt(0.065)).toBe(0);
	expect(blinkAt(0.085)).toBe(0);
	expect(blinkAt(0.12)).toBeLessThan(0.5);
	expect(blinkAt(0.2)).toBe(1);
});
