import { assert, describe, expect, it } from "vitest";

import type { ReviewDetail } from "@/api/types.gen";

import { personalReview, reviewDetailCompleted, reviewTraceOf } from "./fixtures";
import { reviewHistory, reviewNow } from "./ReviewLevel";

const ASKED = new Date("2026-07-28T09:00:00Z");
const after = (minutes: number) => new Date(ASKED.getTime() + minutes * 60_000);

const { startedBy } = reviewDetailCompleted;
const [job] = reviewDetailCompleted.runtime?.jobs ?? [];
assert(job);
assert(startedBy);

const reviewAt = (startedMinutes: number): ReviewDetail => ({
	...reviewDetailCompleted,
	createdAt: ASKED,
	completedAt: after(60),
	startedBy: { ...startedBy, occurredAt: after(-2) },
	runtime: {
		firstStartedAt: null,
		jobs: [{ ...job, attempt: 0, startedAt: after(startedMinutes), completedAt: after(60) }],
	},
});

/** The trace of the review, with one delivery at each of these minutes. */
function traceWith(minutes: readonly (number | null)[]) {
	const trace = reviewTraceOf(reviewDetailCompleted);
	if (trace.content === null) {
		throw new Error("The fixture has no content");
	}
	return {
		...trace,
		content: {
			...trace.content,
			feedback: {
				...trace.content.feedback,
				onWork: minutes.map((minute, index) => ({
					id: `feedback-${String(index)}`,
					resultIds: [],
					state: "DELIVERED" as const,
					deliveredAt: minute === null ? null : after(minute),
					text: null,
					textHidden: false,
					comments: [],
				})),
			},
		},
	};
}

const detailOf = (review: ReviewDetail, key: string, trace?: ReturnType<typeof traceWith>) =>
	reviewHistory(review, trace).find((event) => event.key === key);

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

	it("shows the first delivery that followed the review, not one of an earlier review", () => {
		const event = detailOf(reviewAt(5), "delivered", traceWith([70, null, 62, 10]));
		expect(event?.at).toStrictEqual(after(62));
		expect(event?.detail).toBe("2 min after the review ended");
	});

	it("shows no delivery where none followed", () => {
		expect(detailOf(reviewAt(5), "delivered", traceWith([10, null]))).toBeUndefined();
		expect(detailOf(reviewAt(5), "delivered")).toBeUndefined();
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
			runtime: {
				firstStartedAt: null,
				jobs: [{ ...job, status: "QUEUED", startedAt: null, completedAt: null }],
			},
		};
		expect(reviewNow(queued, after(12))).toBe("It has waited 12 min in the queue so far.");
		expect(reviewNow(queued, after(45))).toBe(
			"It has waited 45 min in the queue so far, a long wait.",
		);
		expect(reviewNow({ ...queued, contentState: "HIDDEN" }, after(45))).toBeUndefined();
		const retry = {
			...queued,
			runtime: { firstStartedAt: null, jobs: [{ ...job, attempt: 1, startedAt: null }] },
		};
		expect(reviewNow(retry, after(45))).toBeUndefined();
		expect(reviewNow(personalReview(queued), after(45))).toBeUndefined();
	});
});
