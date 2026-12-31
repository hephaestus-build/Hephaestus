import { describe, expect, it } from "vitest";

import { codeReviewsOf, mergedQuery, reviewedQuery } from "./code-reviews";

const TYPE = {
	key: "gitlab.merge_request",
	provider: "GITLAB",
	noun: { one: "merge request", many: "merge requests" },
};
const DAYS = { from: "2026-12-01", to: "2026-12-31" };
const total = (count: number, query: string) => ({ total: { count, query } });

describe("the questions of the code reviews", () => {
	it("ask for the merged requests of the days, and for those with a review", () => {
		const merged = {
			type: ["gitlab.merge_request"],
			stage: "merged",
			from: "2026-12-01",
			to: "2026-12-31",
		};
		expect(mergedQuery(TYPE.key, DAYS)).toStrictEqual(merged);
		expect(reviewedQuery(TYPE.key, DAYS)).toStrictEqual({ ...merged, measure: "first-review" });
	});
});

describe("codeReviewsOf", () => {
	it("has both totals of the server with their queries", () => {
		expect(codeReviewsOf(TYPE, total(9, "merged"), total(7, "reviewed"))).toStrictEqual({
			...TYPE,
			merged: { count: 9, query: "merged" },
			reviewed: { count: 7, query: "reviewed" },
		});
	});

	it("keeps a zero of the server: nothing merged had a review", () => {
		expect(codeReviewsOf(TYPE, total(9, "merged"), total(0, "reviewed"))?.reviewed.count).toBe(0);
	});

	it("has no entry without one of the totals, or with nothing merged", () => {
		expect(codeReviewsOf(TYPE, {}, total(7, "reviewed"))).toBeUndefined();
		expect(codeReviewsOf(TYPE, total(9, "merged"), {})).toBeUndefined();
		expect(codeReviewsOf(TYPE, total(0, "merged"), total(0, "reviewed"))).toBeUndefined();
	});
});
