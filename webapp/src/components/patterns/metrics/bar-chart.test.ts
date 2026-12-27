import { describe, expect, it } from "vitest";

import { peakIndex, trackRows } from "./bar-chart";

it("distinguishes a withheld count from a measured zero", () => {
	expect(
		trackRows([
			{ start: 1, count: null },
			{ start: 2, count: 0 },
			{ start: 3, count: 4 },
		]),
	).toStrictEqual([
		{ start: 1, count: 0, rest: 0, withheld: true },
		{ start: 2, count: 0, rest: 4, withheld: false },
		{ start: 3, count: 4, rest: 0, withheld: false },
	]);
});

describe("peakIndex", () => {
	it("marks the first bucket with the most, and none when nothing happened", () => {
		expect(peakIndex([1, 4, 2, 4])).toBe(1);
		expect(peakIndex([0, 0])).toBeUndefined();
		expect(peakIndex([])).toBeUndefined();
	});
});
