import { describe, expect, it } from "vitest";

import {
	ALL_TIME,
	REVIEW_RANGE_DEFS,
	REVIEW_RANGE_OPTIONS,
	reviewRangeStart,
	UTC_DAY_MS,
} from "./review-range";

describe("the overview's ranges", () => {
	it("offers 12 months between 90 days and all time", () => {
		expect(REVIEW_RANGE_OPTIONS.map((option) => option.value)).toStrictEqual([
			"today",
			"7d",
			"30d",
			"90d",
			"1y",
			ALL_TIME,
		]);
		expect(REVIEW_RANGE_OPTIONS).toContainEqual({
			value: "1y",
			label: "Last 12 months",
			shortLabel: "12 months",
		});
		expect(REVIEW_RANGE_DEFS["1y"].during).toBe("in the last 12 months");
		expect(REVIEW_RANGE_DEFS["1y"].previous).toBe("the previous 12 months");
	});

	it("starts the 12 months at UTC midnight 364 days back, so the year includes today", () => {
		const start = reviewRangeStart(Date.parse("2026-12-03T23:30:00Z"), "1y");
		expect(start).toStrictEqual(new Date("2025-12-04T00:00:00Z"));
		// The period it is set against is the 365 days before, which ends where the range starts.
		expect(new Date(start.getTime() - REVIEW_RANGE_DEFS["1y"].days * UTC_DAY_MS)).toStrictEqual(
			new Date("2024-12-04T00:00:00Z"),
		);
	});
});
