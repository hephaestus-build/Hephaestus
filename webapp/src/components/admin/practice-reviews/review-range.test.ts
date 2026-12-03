import { subDays } from "date-fns";
import { describe, expect, it } from "vitest";

import {
	ALL_TIME,
	REVIEW_RANGE_DEFS,
	REVIEW_RANGE_OPTIONS,
	reviewRangeStart,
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
		expect(REVIEW_RANGE_DEFS["1y"].previous).toBe("the previous 12 months");
	});

	it("starts the 12 months at local midnight 364 days back, so the year includes today", () => {
		const now = new Date(2026, 11, 3, 15, 30);
		const start = reviewRangeStart(now.getTime(), "1y");
		expect(start).toStrictEqual(new Date(2025, 11, 4));
		// The period it is set against is the 365 days before, which ends where the range starts.
		expect(subDays(start, REVIEW_RANGE_DEFS["1y"].days)).toStrictEqual(new Date(2024, 11, 4));
	});
});
