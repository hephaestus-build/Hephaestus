import type { ReviewDetail, ReviewCalls, ReviewTrace } from "@/api/types.gen";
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
	/** Absent where the review shows no checks, so there is nothing to add to its list. */
	trace: PanelState<{ trace: ReviewTrace }> | undefined;
	/** What became of the feedback for the work, or why nothing was posted there. */
	workFeedback: string | undefined;
	cancellation: ReviewActionsProps;
}

export function useReviewController(workspaceSlug: string, reviewId: string): ReviewController {
	const { reviewQuery, ...record } = useReviewRecord(workspaceSlug, reviewId);
	const { traceQuery, callsQuery, ...explanation } = useReviewTrace(
		workspaceSlug,
		reviewId,
		reviewQuery.data,
	);
	return {
		...record,
		...explanation,
		workFeedback: useWorkFeedback(workspaceSlug, reviewId, reviewQuery.data),
		review: lastReadState(reviewQuery, (review) => ({ status: "ready" as const, review })),
		refreshFailure: combineReadFailures(
			[reviewQuery, traceQuery, callsQuery].filter(keepsLastRead),
		),
	};
}
