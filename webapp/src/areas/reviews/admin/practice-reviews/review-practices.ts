import type {
	ReviewDetail,
	ReviewPractice,
	ReviewTraceContent,
	ReviewTraceFeedbackOnWork,
	ReviewTraceResult,
} from "@/api/types.gen";
import type { PlannedPractice } from "@/areas/reviews/practice-trace/PlannedPracticeList";
import { outcomeCounts } from "@/areas/reviews/practice-trace/review-saw";
import { definitionFor } from "@/components/patterns/status/status-def";
import {
	isActiveReview,
	REVIEW_PRACTICE_STATUS_DEFS,
	reviewReasonSentence,
} from "@/components/practice-vocabulary/review-status-defs";
import { hasText } from "@/lib/text";

export const NO_RECORD_OF_ITS_RUN = "This review has no record of its run.";

/** What the list of a review says about one of its practices. */
export function plannedPractice(
	review: Pick<ReviewDetail, "status">,
	practice: ReviewPractice,
): PlannedPractice {
	return {
		practiceSlug: practice.practiceSlug,
		practiceName: practice.practiceName,
		status: practice.status,
		results: practice.results,
		reason: practiceReason(practice, isActiveReview(review.status)),
	};
}

function practiceReason(practice: ReviewPractice, active: boolean): string | null {
	if (hasText(practice.reason)) {
		return reviewReasonSentence(practice.reason) ?? practice.reason;
	}
	const { status } = practice;
	if (status === "DONE" || status === "FAILED" || status === "WITHHELD") {
		return null;
	}
	return active
		? definitionFor(REVIEW_PRACTICE_STATUS_DEFS, status).description
		: NO_RECORD_OF_ITS_RUN;
}

/**
 * A review that waits for its next attempt has started before. Without its
 * jobs, as for a personal review, nobody can say which of the two a queued review is.
 */
export function neverStarted(review: Pick<ReviewDetail, "status" | "runtime">): boolean {
	return (
		review.status === "QUEUED" &&
		review.runtime !== null &&
		review.runtime.jobs.every((job) => job.attempt === 0 && job.startedAt === null)
	);
}

/** One observation, and the feedback that rests on it. */
export interface TracedObservation {
	result: ReviewTraceResult;
	onWork: ReviewTraceFeedbackOnWork[];
	onPracticePage: boolean;
}

export function hasOneObservation({ results }: Pick<ReviewPractice, "results">): boolean {
	const counts = results === null ? [] : outcomeCounts({ results });
	return counts.length === 1 && counts[0]?.n === 1;
}

/**
 * The only observation of a practice, or undefined where it has none or several. Several stand as
 * counts, and the counts open them.
 */
export function onlyObservation(
	content: ReviewTraceContent,
	{ practiceSlug, results }: Pick<ReviewPractice, "practiceSlug" | "results">,
): TracedObservation | undefined {
	const result = content.results.shown.find((shown) => shown.practiceSlug === practiceSlug);
	if (result === undefined || !hasOneObservation({ results })) {
		return undefined;
	}
	return {
		result,
		onWork: content.feedback.onWork.filter(({ resultIds }) => resultIds.includes(result.id)),
		onPracticePage: content.feedback.onPracticePage.some(({ resultIds }) =>
			resultIds.includes(result.id),
		),
	};
}
