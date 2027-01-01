import { describe, expect, it } from "vitest";

import { codeReviewsOf } from "./code-reviews";

const TYPE = {
	key: "gitlab.merge_request",
	provider: "GITLAB",
	noun: { one: "merge request", many: "merge requests" },
};
const count = (of: number, query: string) => ({ count: of, query });

describe("codeReviewsOf", () => {
	it("has both numbers of the server with their queries", () => {
		expect(codeReviewsOf(TYPE, count(9, "merged"), count(7, "reviewed"))).toStrictEqual({
			...TYPE,
			merged: { count: 9, query: "merged" },
			reviewed: { count: 7, query: "reviewed" },
		});
	});

	it("keeps a zero of the server: nothing merged had a review", () => {
		expect(codeReviewsOf(TYPE, count(9, "merged"), count(0, "reviewed"))?.reviewed.count).toBe(0);
	});

	it("has no entry without one of the numbers, or with nothing merged", () => {
		expect(codeReviewsOf(TYPE, undefined, count(7, "reviewed"))).toBeUndefined();
		expect(codeReviewsOf(TYPE, count(9, "merged"), undefined)).toBeUndefined();
		expect(codeReviewsOf(TYPE, count(0, "merged"), count(0, "reviewed"))).toBeUndefined();
	});
});
