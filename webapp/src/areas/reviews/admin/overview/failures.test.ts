import { describe, expect, it } from "vitest";

import { overviewPeriod } from "@/stories/linked-overview-fixtures";

import { needsALook, reviewFailures } from "./failures";

const counts = (failed: number, total: number, today = 0) => ({ failed, total, today });

describe("needsALook", () => {
	it("asks for a look at one failure from today", () => {
		expect(needsALook(counts(1, 900, 1), counts(9, 900))).toBe(true);
	});

	it("stays calm at the usual share, and without a period to compare with", () => {
		expect(needsALook(counts(61, 3000), counts(41, 2000))).toBe(false);
		expect(needsALook(counts(9, 20), undefined)).toBe(false);
	});

	it("asks for a look from three failures that are clearly more than usual", () => {
		expect(needsALook(counts(3, 50), counts(1, 50))).toBe(true);
		expect(needsALook(counts(2, 50), counts(0, 50))).toBe(false);
	});
});

it("counts the failures of the last day as today's", () => {
	const { overview } = overviewPeriod("normal", "7d");
	const failing = (buckets: typeof overview.buckets, FAILED: number) =>
		buckets.map((bucket) => ({ ...bucket, breakdown: { reviews: { FAILED } } }));
	const today = (failed: number) =>
		reviewFailures({
			...overview,
			buckets: [
				...failing(overview.buckets.slice(0, -1), 1),
				...failing(overview.buckets.slice(-1), failed),
			],
		}).today;
	expect([today(0), today(2)]).toStrictEqual([0, 2]);
});
