import { describe, expect, it } from "vitest";

import { checkCounts, checksLabel, type ReviewSaw } from "./review-saw";

const saw = (
	status: ReviewSaw["status"],
	checks: Partial<ReviewSaw["checks"]> = {},
): ReviewSaw => ({
	status,
	checks: {
		met: 0,
		partlyMet: 0,
		notMet: 0,
		answered: 0,
		doesNotApply: 0,
		couldNotDetermine: 0,
		...checks,
	},
});

describe("what a review saw", () => {
	it("counts its checks, in digits", () => {
		expect(
			checksLabel(
				saw("COMPLETE", { met: 4, partlyMet: 1, notMet: 1, answered: 1, doesNotApply: 1 }),
			),
		).toBe("8 checks");
		expect(checksLabel(saw("PARTIAL", { met: 1 }))).toBe("1 check");
	});

	it("breaks the checks down in one order, leaving out empty counts", () => {
		expect(
			checkCounts(
				saw("COMPLETE", { doesNotApply: 1, notMet: 2, answered: 3, partlyMet: 4, met: 5 }).checks,
			).map((entry) => entry.text),
		).toStrictEqual(["5 met", "4 partly met", "2 not met", "3 answered", "1 does not apply"]);
		expect(
			checkCounts(saw("COMPLETE", { couldNotDetermine: 3 }).checks).map((entry) => entry.text),
		).toStrictEqual(["3 could not determine"]);
	});

	it("says a review with nothing recorded has no checks, yet while it runs", () => {
		expect(checksLabel(saw("RUNNING"))).toBe("No checks yet");
		expect(checksLabel(saw("QUEUED"))).toBe("No checks yet");
		expect(checksLabel(saw("FAILED"))).toBe("No checks");
		expect(checkCounts(saw("FAILED").checks)).toStrictEqual([]);
	});
});
