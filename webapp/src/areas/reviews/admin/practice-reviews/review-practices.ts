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
export const REUSED_OBSERVATION =
	"Nothing that this practice reads had changed, so this review kept what an earlier review observed.";

/** In a scan, such a practice runs once for each file. The review keeps one of those runs. */
export function readsManyFiles(
	review: Pick<ReviewDetail, "kind">,
	practice: Pick<ReviewPractice, "level">,
): boolean {
	return review.kind === "SCAN" && practice.level === "MEMBER";
}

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
	if (reusedEverything(practice)) {
		return REUSED_OBSERVATION;
	}
	if (hasText(practice.reason)) {
		return reviewReasonSentence(practice.reason) ?? practice.reason;
	}
	const { status } = practice;
	if (status === "DONE") {
		return closedUnreviewed(practice) ? NO_RECORD_OF_ITS_RUN : null;
	}
	if (status === "FAILED" || status === "WITHHELD") {
		return null;
	}
	return active
		? definitionFor(REVIEW_PRACTICE_STATUS_DEFS, status).description
		: NO_RECORD_OF_ITS_RUN;
}

/**
 * Earlier scans could mark a practice as withheld even when every item reused a result.
 * The counts also identify those reviews.
 */
function reusedEverything({ itemCounts, results }: ReviewPractice): boolean {
	return results !== null && itemCounts.reused > 0 && itemCounts.reused === itemCounts.listed;
}

/** The end of a scan marks an open practice as done, which must not read as a run without an observation. */
function closedUnreviewed({ results, itemCounts }: ReviewPractice): boolean {
	return results !== null && outcomeCounts({ results }).length === 0 && itemCounts.notReviewed > 0;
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
