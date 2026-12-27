import { skipToken, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { toast } from "@/lib/toast";

import {
	cancelReviewMutation,
	getReviewFileCoverageOptions,
	getReviewOptions,
	getReviewTabCountsQueryKey,
	getReviewTraceOptions,
	listReviewFeedbackChecksOptions,
	listReviewFeedbackOptions,
	listReviewsQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { FeedbackCheck, ReviewDetail, ReviewFileCoverage, ReviewTrace } from "@/api/types.gen";
import {
	ACTIVE_REVIEW_POLL_MS,
	PRACTICE_REVIEW_READS,
} from "@/areas/reviews/admin/practice-reviews/review-search";
import type { ReviewActionsProps } from "@/areas/reviews/admin/practice-reviews/ReviewActions";
import { nothingPostedSentence } from "@/areas/reviews/vocabulary/withholding-defs";
import {
	feedbackPending,
	isActiveReview,
} from "@/components/practice-vocabulary/review-status-defs";
import { type PanelState, panelState } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";
import { BACKGROUND_POLL_MS, retryQuery } from "@/runtime/tanstack-query/query-defaults";

import { useInvalidateOnSettle } from "@/hooks/use-invalidate-on-settle";

export interface ReviewController {
	review: PanelState<{ review: ReviewDetail }>;
	feedbackChecks: PanelState<{ checks: FeedbackCheck[] }>;
	coverage: PanelState<{ coverage: ReviewFileCoverage }>;
	/** Absent where the review shows no observations, so there is nothing to add to its list. */
	trace: PanelState<{ trace: ReviewTrace }> | undefined;
	nothingPosted: string | undefined;
	cancellation: ReviewActionsProps;
}

function isMoving(review: ReviewDetail): boolean {
	return (
		isActiveReview(review.status) ||
		(review.runtime?.jobs ?? []).some((job) => job.processingStatus === "PENDING")
	);
}

export function useReviewController(workspaceSlug: string, reviewId: string): ReviewController {
	const queryClient = useQueryClient();
	const reviewQuery = useQuery({
		...getReviewOptions({ path: { workspaceSlug, reviewId } }),
		retry: retryQuery,
		refetchInterval: ({ state: { data } }) => {
			if (data !== undefined && isMoving(data)) {
				return ACTIVE_REVIEW_POLL_MS;
			}
			return feedbackPending(data?.feedbackAfterReview) ? BACKGROUND_POLL_MS : false;
		},
	});
	const checksOptions = listReviewFeedbackChecksOptions({ path: { workspaceSlug, reviewId } });
	const checksQuery = useQuery({ ...checksOptions, retry: retryQuery });
	const coverageOptions = getReviewFileCoverageOptions({ path: { workspaceSlug, reviewId } });
	const coverageQuery = useQuery({ ...coverageOptions, retry: retryQuery });
	const traceOptions = getReviewTraceOptions({ path: { workspaceSlug, reviewId } });
	const hasObservations = reviewQuery.data !== undefined && reviewQuery.data.results !== null;
	const traceQuery = useQuery({
		...traceOptions,
		queryFn: hasObservations ? traceOptions.queryFn : skipToken,
		retry: retryQuery,
		refetchInterval:
			reviewQuery.data !== undefined && isMoving(reviewQuery.data) ? ACTIVE_REVIEW_POLL_MS : false,
	});
	const onWorkOptions = listReviewFeedbackOptions({
		path: { workspaceSlug },
		query: { reviewId, destination: ["ON_WORK"], size: 100 },
	});
	const onWorkQuery = useQuery({
		...onWorkOptions,
		queryFn: (reviewQuery.data?.feedback.withheld ?? 0) > 0 ? onWorkOptions.queryFn : skipToken,
		retry: retryQuery,
	});

	// Refresh checks, coverage and lists after processing finishes; their last polled state can predate the final results.
	// The work's lists include the read of whether a review of it is still active.
	const settled = reviewQuery.data !== undefined && !isMoving(reviewQuery.data);
	useInvalidateOnSettle(reviewId, reviewQuery.data !== undefined && !settled, [
		checksOptions.queryKey,
		coverageOptions.queryKey,
		traceOptions.queryKey,
		onWorkOptions.queryKey,
		getReviewTabCountsQueryKey({ path: { workspaceSlug } }),
		listReviewsQueryKey({ path: { workspaceSlug }, query: { reviewId } }),
		listReviewsQueryKey({ path: { workspaceSlug }, query: { itemId: reviewQuery.data?.item.id } }),
	]);

	// Cancellation returns a summary, so refresh detail rather than treating that answer as complete.
	const cancelReview = useMutation({
		...cancelReviewMutation(),
		onSuccess: () => {
			void invalidateWorkspaceReads(queryClient, workspaceSlug, PRACTICE_REVIEW_READS);
			toast.success("Review canceled");
		},
		onError: (error) =>
			toast.error("We could not cancel the review", {
				description: problemDetailOf(error, "Try again in a moment."),
			}),
	});

	return {
		review: panelState(reviewQuery, (review) => ({ status: "ready" as const, review })),
		feedbackChecks: panelState(checksQuery, (checks) => ({ status: "ready" as const, checks })),
		coverage: panelState(coverageQuery, (coverage) => ({ status: "ready" as const, coverage })),
		trace: hasObservations
			? panelState(traceQuery, (trace) => ({ status: "ready" as const, trace }))
			: undefined,
		// The sentence speaks for all of the feedback, so a page that does not hold all of it says nothing.
		nothingPosted:
			onWorkQuery.data?.totalPages === 1
				? nothingPostedSentence(onWorkQuery.data.content)
				: undefined,
		cancellation: {
			onCancel: () => cancelReview.mutate({ path: { workspaceSlug, reviewId } }),
			pending: cancelReview.isPending,
		},
	};
}
