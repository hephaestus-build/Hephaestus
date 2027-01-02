import { assert, describe, expect, it } from "vitest";

import type { ReviewDetail } from "@/api/types.gen";

import { personalReview, reviewDetailCompleted } from "@/mocks/fixtures/review-records";
import { reviewHistory, reviewNow } from "./ReviewLevel";

const ASKED = new Date("2026-07-28T09:00:00Z");
const after = (minutes: number) => new Date(ASKED.getTime() + minutes * 60_000);

const { startedBy } = reviewDetailCompleted;
assert(startedBy);

const reviewAt = (startedMinutes: number): ReviewDetail => ({
	...reviewDetailCompleted,
	createdAt: ASKED,
	completedAt: after(60),
	startedBy: { ...startedBy, occurredAt: after(-2) },
	firstStartedAt: after(startedMinutes),
});

const detailOf = (review: ReviewDetail, key: string) =>
	reviewHistory(review).find((event) => event.key === key);

describe("the history of a review", () => {
	it("says how long after its event the review was asked for", () => {
		expect(detailOf(reviewAt(5), "asked")?.detail).toBe("2 min after the event that started it");
	});

	it("names a wait of half an hour or more as long, and no shorter one", () => {
		expect(detailOf(reviewAt(29), "started")?.detail).toBe("after 29 min in the queue");
		expect(detailOf(reviewAt(30), "started")?.detail).toBe(
			"after 30 min in the queue, a long wait",
		);
	});

	it("gives a hidden review no length", () => {
		const hidden = { ...reviewAt(45), contentState: "HIDDEN" as const };
		expect(detailOf(hidden, "started")?.detail).toBeUndefined();
		expect(detailOf(hidden, "asked")?.detail).toBeUndefined();
	});

	it("says how long a review that never started has waited so far", () => {
		const queued: ReviewDetail = {
			...reviewAt(5),
			status: "QUEUED",
			completedAt: null,
			firstStartedAt: null,
		};
		expect(reviewNow(queued, after(12))).toBe("It has waited 12 min in the queue so far.");
		expect(reviewNow(queued, after(45))).toBe(
			"It has waited 45 min in the queue so far, a long wait.",
		);
		expect(reviewNow({ ...queued, contentState: "HIDDEN" }, after(45))).toBeUndefined();
		expect(reviewNow({ ...queued, firstStartedAt: after(5) }, after(45))).toBeUndefined();
		expect(reviewNow(personalReview(queued), after(45))).toBeUndefined();
	});
});
