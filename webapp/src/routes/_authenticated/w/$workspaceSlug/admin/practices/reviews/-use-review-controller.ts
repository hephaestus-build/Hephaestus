import type { ReviewDetail, ReviewCalls } from "@/api/types.gen";
import {
	combineReadFailures,
	keepsLastRead,
	lastReadState,
	type PanelState,
} from "@/lib/panel-state";
import { useReviewTrace } from "@/modules/evaluation/traces/use-review-trace";
import { useReviewRecord } from "@/modules/reviews/history/use-review-record";
import type { ReviewActionsProps } from "@/modules/reviews/review/ReviewActions";
import { feedbackSentence } from "@/modules/reviews/runs/shared/feedback-after-review";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

export interface ReviewController {
	review: PanelState<{ review: ReviewDetail }>;
	/** Set while the connection or the server fails, so the parts that are ready show their last known state. */
	refreshFailure: RefreshFailure | undefined;
	calls: PanelState<{ journal: ReviewCalls }>;
	/** What became of the feedback for the work. */
	workFeedback: string | undefined;
	cancellation: ReviewActionsProps;
}

export function useReviewController(workspaceSlug: string, reviewId: string): ReviewController {
	const { reviewQuery, ...record } = useReviewRecord(workspaceSlug, reviewId);
	const { callsQuery, calls } = useReviewTrace(workspaceSlug, reviewId, reviewQuery.data);
	return {
		...record,
		calls,
		workFeedback: feedbackSentence(reviewQuery.data?.feedbackAfterReview, "work"),
		review: lastReadState(reviewQuery, (review) => ({ status: "ready" as const, review })),
		refreshFailure: combineReadFailures([reviewQuery, callsQuery].filter(keepsLastRead)),
	};
}
