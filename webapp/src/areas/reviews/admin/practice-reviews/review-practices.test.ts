import { describe, expect, it } from "vitest";

import type { ReviewDetail, ReviewPractice } from "@/api/types.gen";

import { resultCounts, reviewDetailCompleted, reviewTraceOf } from "./fixtures";
import { NO_RECORD_OF_ITS_RUN, onlyObservation, plannedPractice } from "./review-practices";

function firstPractice(): ReviewPractice {
	const [practice] = reviewDetailCompleted.practices;
	if (practice === undefined) {
		throw new Error("The completed review must have a practice");
	}
	return practice;
}

const first = firstPractice();

const none = resultCounts([]);
const RUNNING = { ...reviewDetailCompleted, status: "RUNNING" } as const;

function planned(
	practice: Partial<ReviewPractice>,
	review: Pick<ReviewDetail, "status"> = reviewDetailCompleted,
) {
	return plannedPractice(review, { ...first, ...practice });
}

describe("why a practice stands where it does", () => {
	it("gives the reason of the practice, and none where the list itself says that none is given", () => {
		expect(planned({ status: "DONE" }).reason).toBeNull();
		expect(planned({ status: "DONE", results: null }).reason).toBeNull();
		expect(planned({ status: "WITHHELD", reason: null }).reason).toBeNull();
		expect(planned({ status: "WITHHELD", reason: "EXECUTION_FAILED" }).reason).toBe(
			"The review gave no usable answer for this practice.",
		);
		expect(planned({ status: "WITHHELD", reason: "CALL_UNKNOWN" }).reason).toBe(
			"Hephaestus could not confirm a model call after a retry.",
		);
		// A practice that lacks a linked issue names that, and not a lost run.
		expect(planned({ status: "WITHHELD", reason: "LINKED_WORK_NOT_ACCESSIBLE" }).reason).toBe(
			"It needs an issue in another repository that Hephaestus did not read.",
		);
	});

	it("says that there is no record where the review ended before the practice did", () => {
		for (const status of ["QUEUED", "READY", "RUNNING"] as const) {
			expect(planned({ status }).reason).toBe(NO_RECORD_OF_ITS_RUN);
		}
		// The end of a scan marks it as done.
		const itemCounts = { listed: 3, reviewed: 0, withheld: 1, notReviewed: 2 };
		expect(planned({ status: "DONE", results: none, itemCounts }).reason).toBe(
			NO_RECORD_OF_ITS_RUN,
		);
		expect(planned({ status: "RUNNING" }, RUNNING).reason).toBe("Being reviewed now.");
	});

	it.each([
		["had no file to read", { listed: 0, reviewed: 0, withheld: 0, notReviewed: 0 }],
		["had every file withheld", { listed: 2, reviewed: 0, withheld: 2, notReviewed: 0 }],
	])("misses no record where a practice %s", (_case, itemCounts) => {
		expect(planned({ status: "DONE", results: none, itemCounts }).reason).toBeNull();
	});
});

describe("the only observation of a practice", () => {
	const { content } = reviewTraceOf(reviewDetailCompleted);
	if (content === null) {
		throw new Error("The trace of a shown review has content");
	}

	it("comes with the feedback that rests on it, and no other", () => {
		const observation = onlyObservation(content, first);
		expect(observation?.result.practiceSlug).toBe(first.practiceSlug);
		const withOther = {
			...content,
			feedback: {
				...content.feedback,
				onWork: content.feedback.onWork.flatMap((feedback) => [
					feedback,
					{ ...feedback, id: `${feedback.id}-other`, resultIds: ["another-result"] },
				]),
				onPracticePage: [{ id: "page", resultIds: ["another-result"] }],
			},
		};
		expect(onlyObservation(withOther, first)).toStrictEqual({
			...observation,
			onPracticePage: false,
		});
	});

	it("is absent where the practice has several, or its counts are private", () => {
		expect(
			onlyObservation(content, { ...first, results: resultCounts(["MET", "MET"]) }),
		).toBeUndefined();
		expect(
			onlyObservation(content, { ...first, results: resultCounts(["MET", "NOT_MET"]) }),
		).toBeUndefined();
		expect(onlyObservation(content, { ...first, results: null })).toBeUndefined();
	});
});
