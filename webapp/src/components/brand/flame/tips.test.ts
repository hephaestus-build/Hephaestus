import { expect, it } from "vitest";

import { createPlay } from "./play";
import { createTips } from "./tips";

const frame = 1 / 60;
const tip = (index: number) =>
	[
		{ x: 0.64, y: 0.11 },
		{ x: 0.35, y: 0.2 },
		{ x: 0.24, y: 0.18 },
	][index];

it("bends the near tip first and curls the end behind it, even in profile", () => {
	const play = createPlay();
	const stir = createTips(7);
	const at = { x: 0.24, y: 0.18 };
	play.point(-0.26, 0.32, true);
	const moments = Array.from({ length: 9 }, () =>
		stir(frame, 1, at, tip, Math.PI / 2, play.step(frame)),
	);
	const near = moments.at(-1)?.motion[1];
	expect(near?.z.bend).toBeLessThan(-0.1);
	expect(near?.z.curl).toBeGreaterThan(Number(near?.z.bend));
	expect(moments.at(-1)?.motion[0]?.z.bend).toBeCloseTo(0);
	play.press();
	play.release();
	const released = Array.from({ length: 8 }, () =>
		stir(frame, 1, at, tip, Math.PI / 2, play.step(frame)),
	);
	expect(released.at(-1)?.source).toBe(1);
});

const idle = (seed: number) => {
	const stir = createTips(seed);
	return Array.from({ length: 180 }, () =>
		Number(stir(frame, 1, { x: 0, y: 0 }, tip, 0).motion[0]?.x.curl),
	);
};

it("varies the idle draft without displacing the resting tip at startup", () => {
	const a = idle(3);
	const b = idle(13);
	expect(a[0]).toBeCloseTo(0, 5);
	expect(a).not.toStrictEqual(b);
	expect(Math.max(...a) - Math.min(...a)).toBeGreaterThan(0.03);
	expect(Math.max(...a.slice(1).map((value, i) => Math.abs(value - Number(a[i]))))).toBeLessThan(
		0.02,
	);
});
