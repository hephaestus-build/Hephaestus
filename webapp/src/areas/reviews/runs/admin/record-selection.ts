import type { RecordRef } from "@/domain/reviews/review-runs";
import type { PracticeReviewLevel } from "./review-levels";
import type { ReviewSelection } from "./review-selection";

/** The trace of one record. */
export function traceLevel(record: RecordRef): PracticeReviewLevel {
	return { kind: "trace", id: `${record.kind}:${record.id}` };
}

export function recordSelection(
	record: RecordRef,
	context: { reviewId?: string; checkId?: string } = {},
): ReviewSelection | undefined {
	switch (record.kind) {
		case "review": {
			return { kind: "review", reviewId: record.id };
		}
		case "check": {
			return { kind: "check", checkId: record.id, reviewId: context.reviewId };
		}
		case "problem": {
			return context.checkId === undefined
				? undefined
				: { kind: "check", checkId: context.checkId, reviewId: context.reviewId };
		}
		case "feedback": {
			return { kind: "feedback", feedbackId: record.id, reviewId: context.reviewId };
		}
		case "practice": {
			return { kind: "practice", practiceSlug: record.id };
		}
		case "item": {
			return { kind: "item", itemId: record.id };
		}
	}
}

/** The record a selection tracks, which its trace stands on. */
export function selectionRecord(selection: ReviewSelection): RecordRef {
	switch (selection.kind) {
		case "review": {
			return { kind: "review", id: selection.reviewId };
		}
		case "check": {
			return { kind: "check", id: selection.checkId };
		}
		case "feedback": {
			return { kind: "feedback", id: selection.feedbackId };
		}
		case "practice": {
			return { kind: "practice", id: selection.practiceSlug };
		}
		case "item": {
			return { kind: "item", id: selection.itemId };
		}
	}
}
