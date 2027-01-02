import { describe, expect, it } from "vitest";

import type { ReviewDetail, ReviewPractice } from "@/api/types.gen";

import { checkCounts, reviewDetailCompleted, reviewTraceOf } from "@/mocks/fixtures/review-records";
import { NO_RECORD_OF_ITS_RUN, onlyCheck, plannedPractice } from "./review-practices";

function firstPractice(): ReviewPractice {
	const [practice] = reviewDetailCompleted.practices;
	if (practice === undefined) {
		throw new Error("The completed review must have a practice");
	}
	return practice;
}

const first = firstPractice();

const RUNNING = { ...reviewDetailCompleted, status: "RUNNING" } as const;

function planned(
	practice: Partial<ReviewPractice>,
	review: Pick<ReviewDetail, "status"> = reviewDetailCompleted,
) {
	return plannedPractice(review, { ...first, ...practice });
}

describe("a withheld practice that somebody has to act on", () => {
	it("is marked by its reason, and only while it is withheld", () => {
		expect(planned({ status: "WITHHELD", reason: "item_capability_unsupported" }).needsAction).toBe(
			true,
		);
		expect(planned({ status: "WITHHELD", reason: "PRACTICES_DISABLED" }).needsAction).toBe(false);
		expect(planned({ status: "FAILED", reason: "item_capability_unsupported" }).needsAction).toBe(
			false,
		);
	});
});

describe("why a practice stands where it does", () => {
	it("gives the reason of the practice, and none where the list itself says that none is given", () => {
		expect(planned({ status: "DONE" }).reason).toBeNull();
		expect(planned({ status: "DONE", checks: null }).reason).toBeNull();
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
		expect(planned({ status: "RUNNING" }, RUNNING).reason).toBe("Being reviewed now.");
	});
});

describe("the only check of a practice", () => {
	const { content } = reviewTraceOf(reviewDetailCompleted);
	if (content === null) {
		throw new Error("The trace of a shown review has content");
	}

	it("comes with the feedback that rests on it, and no other", () => {
		const check = onlyCheck(content, first);
		expect(check?.check.practiceSlug).toBe(first.practiceSlug);
		const withOther = {
			...content,
			feedback: {
				...content.feedback,
				onWork: content.feedback.onWork.flatMap((feedback) => [
					feedback,
					{ ...feedback, id: `${feedback.id}-other`, checkIds: ["another-check"] },
				]),
				onPracticePage: [{ id: "page", checkIds: ["another-check"] }],
			},
		};
		expect(onlyCheck(withOther, first)).toStrictEqual({
			...check,
			onPracticePage: false,
		});
	});

	it("is absent where the practice has several, or its counts are private", () => {
		expect(onlyCheck(content, { ...first, checks: checkCounts(["MET", "MET"]) })).toBeUndefined();
		expect(
			onlyCheck(content, { ...first, checks: checkCounts(["MET", "NOT_MET"]) }),
		).toBeUndefined();
		expect(onlyCheck(content, { ...first, checks: null })).toBeUndefined();
	});
});
