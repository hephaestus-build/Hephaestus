import type {
	ReviewDetail,
	ReviewPractice,
	ReviewTraceContent,
	ReviewTraceFeedbackOnWork,
	ReviewTraceCheck,
} from "@/api/types.gen";
import type { PlannedPractice } from "@/areas/reviews/runs/trace/PlannedPracticeList";
import { outcomeCounts } from "@/areas/reviews/runs/trace/review-saw";
import { definitionFor } from "@/components/patterns/status/status-def";
import {
	isActiveReview,
	REVIEW_PRACTICE_STATUS_DEFS,
	reviewReasonSentence,
	withheldNeedsAction,
} from "@/domain/reviews/review-status-defs";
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
		checks: practice.checks,
		reason: practiceReason(practice, isActiveReview(review.status)),
		needsAction: withheldNeedsAction(practice.status, practice.reason),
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

/** Staff read no start of a personal review, so nobody can say whether a queued one has run before. */
export function neverStarted(
	review: Pick<ReviewDetail, "status" | "audience" | "firstStartedAt">,
): boolean {
	return (
		review.status === "QUEUED" && review.audience !== "PERSONAL" && review.firstStartedAt === null
	);
}

/** One check, and the feedback that rests on it. */
export interface TracedCheck {
	check: ReviewTraceCheck;
	onWork: ReviewTraceFeedbackOnWork[];
	onPracticePage: boolean;
}

export function hasOneCheck({ checks }: Pick<ReviewPractice, "checks">): boolean {
	const counts = checks === null ? [] : outcomeCounts({ checks });
	return counts.length === 1 && counts[0]?.n === 1;
}

/**
 * The only check of a practice, or undefined where it has none or several. Several stand as
 * counts, and the counts open them.
 */
export function onlyCheck(
	content: ReviewTraceContent,
	{ practiceSlug, checks }: Pick<ReviewPractice, "practiceSlug" | "checks">,
): TracedCheck | undefined {
	const check = content.checks.shown.find((shown) => shown.practiceSlug === practiceSlug);
	if (check === undefined || !hasOneCheck({ checks })) {
		return undefined;
	}
	return {
		check,
		onWork: content.feedback.onWork.filter(({ checkIds }) => checkIds.includes(check.id)),
		onPracticePage: content.feedback.onPracticePage.some(({ checkIds }) =>
			checkIds.includes(check.id),
		),
	};
}
