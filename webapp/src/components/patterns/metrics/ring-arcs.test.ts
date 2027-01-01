import { describe, expect, it } from "vitest";

import { ringArcs } from "./ring-arcs";

const part = (key: string, value: number) => ({ key, value, colorClass: `text-${key}` });
const rounded = (value: number) => Math.round(value * 10) / 10;
const arcsOf = (values: number[]) =>
	ringArcs(values.map((value, index) => part(`part-${index}`, value))).map(
		({ length, offset }) => ({ length: rounded(length), offset: rounded(offset) }),
	);

describe("ringArcs", () => {
	it("closes the ring for one part alone", () => {
		expect(ringArcs([part("only", 3)])).toStrictEqual([
			{ key: "only", colorClass: "text-only", length: 100, offset: 0 },
		]);
	});

	it("takes the gaps off first and keeps the proportion of the parts", () => {
		// Two gaps of 3 leave 94, which 1 and 9 share as 9.4 and 84.6.
		expect(arcsOf([1, 9])).toStrictEqual([
			{ length: 9.4, offset: 1.5 },
			{ length: 84.6, offset: 13.9 },
		]);
	});

	it("starts each arc one gap after the end of the arc before", () => {
		expect(arcsOf([2, 3, 5])).toStrictEqual([
			{ length: 18.2, offset: 1.5 },
			{ length: 27.3, offset: 22.7 },
			{ length: 45.5, offset: 53 },
		]);
	});

	it("keeps a very small part in view and takes its length from the others", () => {
		expect(arcsOf([1, 999])).toStrictEqual([
			{ length: 1.5, offset: 1.5 },
			{ length: 92.5, offset: 6 },
		]);
	});

	it("never draws a larger part shorter than a smaller one", () => {
		// The least arc for 1 takes room from the others, and the share of 2 then falls below it too.
		// The lengths are not rounded here: 1.49 and 1.5 round to the same number.
		expect(
			ringArcs([part("one", 1), part("two", 2), part("rest", 118)]).map(({ length }) => length),
		).toStrictEqual([1.5, 1.5, 88]);
	});

	it("draws no arc for a part without a value", () => {
		expect(ringArcs([part("none", 0), part("all", 4)]).map(({ key }) => key)).toStrictEqual([
			"all",
		]);
		expect(ringArcs([])).toStrictEqual([]);
	});
});
