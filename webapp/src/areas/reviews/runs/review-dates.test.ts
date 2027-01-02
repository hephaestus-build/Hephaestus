import { HttpResponse, http } from "msw";
import { assert, describe, expect, it } from "vitest";

import { getReview, listReviews } from "@/api/sdk.gen";
import { reviewDetailCompleted, reviews } from "@/mocks/fixtures/review-records";
import { server } from "@/mocks/server";

const ISO = "2026-07-24T10:30:00.000Z";

/**
 * A call of the generated client must turn the dates of its answer into the `Date` values that its
 * types name. The compiler cannot see whether the generator did that. Every operation goes through
 * the same setting, so the reads of reviews stand for all of them.
 */
describe("the dates of a review from the API", () => {
	it("are dates inside a page too, where the recursion could quietly stop", async () => {
		server.use(
			http.get("*/workspaces/:slug/practices/reviews", () =>
				HttpResponse.json({
					content: [{ ...reviews[0], createdAt: ISO }],
					page: 0,
					size: 20,
					totalElements: 1,
					totalPages: 1,
				}),
			),
		);

		const { data } = await listReviews({ path: { workspaceSlug: "acme" } });
		const createdAt = data?.content[0]?.createdAt;

		// Not `instanceof` alone: a transformer that fabricated `new Date()` would satisfy that while
		// losing the instant the server sent.
		assert(createdAt instanceof Date);
		expect(createdAt.toISOString()).toBe(ISO);
	});

	it("revive a completion only when the server recorded it", async () => {
		const path = { workspaceSlug: "acme", reviewId: reviewDetailCompleted.id };
		const endpoint = "*/workspaces/:slug/practices/reviews/:reviewId";
		const answer = (completedAt: string | null) =>
			http.get(endpoint, () => HttpResponse.json({ ...reviewDetailCompleted, completedAt }));

		server.use(answer(ISO));
		const completed = await getReview({ path });
		const completedAt = completed.data?.completedAt;
		assert(completedAt instanceof Date);
		expect(completedAt.toISOString()).toBe(ISO);

		// new Date(null) creates a real epoch date; a missing time must stay absent.
		server.use(answer(null));
		const running = await getReview({ path });
		expect(running.data?.completedAt).toBeNull();
	});
});
