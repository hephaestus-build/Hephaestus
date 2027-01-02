import { describe, expect, it } from "vitest";

import {
	carriedScope,
	clearedScope,
	clearedScopeFilters,
} from "@/modules/reviews/history/review-scope";
import { onePracticeQuery, reviewsQuery, reviewsSearchSchema } from "./review-search";

describe("practice review search", () => {
	it("canonicalizes invalid URL filters", () => {
		const reviews = reviewsSearchSchema.parse({
			status: ["FAILED", "FAILED", "unknown"],
			from: "2026-08-10",
			to: "2026-08-01",
		});

		expect(reviews.status).toStrictEqual(["FAILED"]);
		expect(reviews.to).toBeUndefined();
	});

	it("gives the reviews list the same day window as its sibling lists, alongside the status", () => {
		const search = reviewsSearchSchema.parse({
			status: ["COMPLETE", "FAILED"],
			from: "2026-07-01",
			to: "2026-07-03",
		});
		const query = reviewsQuery(search, 25);

		expect(query.from?.getDate()).toBe(1);
		expect(query.from?.getHours()).toBe(0);
		expect(query.to?.getDate()).toBe(4);
		expect(query.status).toStrictEqual(["COMPLETE", "FAILED"]);
	});

	it("drops a status a review cannot have", () => {
		expect(reviewsSearchSchema.parse({ status: ["ON_HOLD", "FAILED"] }).status).toStrictEqual([
			"FAILED",
		]);
	});

	it("sends the queue state a figure of the queue set, and drops one the queue does not count", () => {
		expect(reviewsQuery(reviewsSearchSchema.parse({ queueState: "WAITING" }), 25).queueState).toBe(
			"WAITING",
		);
		expect(reviewsSearchSchema.parse({ queueState: "QUEUED" }).queueState).toBeUndefined();
		expect(reviewsQuery(reviewsSearchSchema.parse({}), 25).queueState).toBeUndefined();
	});

	it("drops a reviews window that ends before it starts, rather than querying an empty range", () => {
		expect(reviewsSearchSchema.parse({ from: "2026-08-10", to: "2026-08-01" }).to).toBeUndefined();
		// A bare upper bound is not a window at all, and the endpoint would read it as "everything
		// before this day".
		expect(reviewsSearchSchema.parse({ to: "2026-08-01" }).to).toBeUndefined();
	});

	it("sends the time order, and drops a word that the list does not know", () => {
		expect(reviewsQuery(reviewsSearchSchema.parse({ order: "OLDEST" }), 25).sort).toBe("OLDEST");
		expect(reviewsQuery(reviewsSearchSchema.parse({}), 25).sort).toBeUndefined();
		// A `sort=name` arriving from another route is not an ordering this list has.
		expect(reviewsSearchSchema.parse({ order: "name" }).order).toBeUndefined();
	});

	it("carries the time order to the next tab, and no other ordering", () => {
		expect(carriedScope({ from: "2026-09-01", order: "OLDEST" })).toStrictEqual({
			from: "2026-09-01",
			order: "OLDEST",
		});
		expect(carriedScope({ from: "2026-09-01", order: "name" })).toStrictEqual({
			from: "2026-09-01",
		});
	});

	it("clears the time order with the scope, but not with the filters", () => {
		expect(clearedScope()).toHaveProperty("order", undefined);
		expect(clearedScopeFilters()).not.toHaveProperty("order");
	});

	it("names the one practice a list narrows to", () => {
		expect(onePracticeQuery({ practiceSlug: ["y"] })).toBe("y");
		expect(onePracticeQuery({ practiceSlug: ["y", "z"] })).toBeUndefined();
		expect(onePracticeQuery({})).toBeUndefined();
	});

	it("reads only a valid item id and UUID record ids", () => {
		const search = reviewsSearchSchema.parse({ itemId: "0", reviewId: "not-a-uuid" });

		expect(search.itemId).toBeUndefined();
		expect(search.reviewId).toBeUndefined();
	});
});

it("keeps a retired work kind removable and discards malformed kind filters", () => {
	const itemKind = "tracker.ticket";
	expect(reviewsSearchSchema.parse({ itemKind }).itemKind).toBe(itemKind);
	for (const invalid of [
		undefined,
		14,
		"ticket",
		"tracker.",
		"tracker.ticket?",
		`tracker.${"x".repeat(57)}`,
	]) {
		expect(reviewsSearchSchema.parse({ itemKind: invalid }).itemKind).toBeUndefined();
	}
});
