import type { ReviewDetail, ReviewCalls } from "@/api/types.gen";
import { useReviewTrace } from "@/areas/evaluation/traces/use-review-trace";
import type { ReviewActionsProps } from "@/areas/reviews/runs/admin/ReviewActions";
import { useReviewRecord } from "@/areas/reviews/runs/use-review-record";
import { useWorkFeedback } from "@/areas/reviews/runs/use-work-feedback";
import {
	combineReadFailures,
	keepsLastRead,
	lastReadState,
	type PanelState,
} from "@/lib/panel-state";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

export interface ReviewController {
	review: PanelState<{ review: ReviewDetail }>;
	/** Set while the connection or the server fails, so the parts that are ready show their last known state. */
	refreshFailure: RefreshFailure | undefined;
	calls: PanelState<{ journal: ReviewCalls }>;
	/** What became of the feedback for the work, or why nothing was posted there. */
	workFeedback: string | undefined;
	cancellation: ReviewActionsProps;
}

export function useReviewController(workspaceSlug: string, reviewId: string): ReviewController {
	const { reviewQuery, ...record } = useReviewRecord(workspaceSlug, reviewId);
	const { callsQuery, calls } = useReviewTrace(workspaceSlug, reviewId, reviewQuery.data);
	return {
		...record,
		calls,
		workFeedback: useWorkFeedback(workspaceSlug, reviewId, reviewQuery.data),
		review: lastReadState(reviewQuery, (review) => ({ status: "ready" as const, review })),
		refreshFailure: combineReadFailures([reviewQuery, callsQuery].filter(keepsLastRead)),
	};
}
