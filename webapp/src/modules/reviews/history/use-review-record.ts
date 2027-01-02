import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
	cancelReviewMutation,
	getReviewOptions,
	getReviewTabCountsQueryKey,
	listReviewsQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { feedbackPending, isActiveReview } from "@/domain/reviews/review-status-defs";
import { useInvalidateOnSettle } from "@/lib/hooks/use-invalidate-on-settle";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { PRACTICE_REVIEW_READS } from "@/modules/reviews/review/shared/review-reads";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";
import {
	ACTIVE_POLL_MS,
	BACKGROUND_POLL_MS,
	retryQuery,
} from "@/runtime/tanstack-query/query-defaults";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export function useReviewRecord(workspaceSlug: string, reviewId: string) {
	const queryClient = useQueryClient();
	const reviewOptions = getReviewOptions({ path: { workspaceSlug, reviewId } });
	const reviewQuery = useQuery({
		...reviewOptions,
		retry: retryQuery,
		refetchInterval: ({ state: { data } }) => {
			if (data !== undefined && isActiveReview(data.status)) {
				return ACTIVE_POLL_MS;
			}
			return feedbackPending(data?.feedbackAfterReview) ? BACKGROUND_POLL_MS : false;
		},
	});

	// Read the other parts again when the review ends: their last state can predate the final checks.
	// The work's lists include the read of whether a review of it is still active.
	const settled = reviewQuery.data !== undefined && !isActiveReview(reviewQuery.data.status);
	useInvalidateOnSettle(reviewId, reviewQuery.data !== undefined && !settled, [
		getReviewTabCountsQueryKey({ path: { workspaceSlug } }),
		listReviewsQueryKey({ path: { workspaceSlug }, query: { reviewId } }),
		listReviewsQueryKey({ path: { workspaceSlug }, query: { itemId: reviewQuery.data?.item.id } }),
	]);

	useQueryReadRefusal(reviewOptions.queryKey, reviewQuery.isError, reviewQuery.error);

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
		reviewQuery,
		cancellation: {
			onCancel: () => cancelReview.mutate({ path: { workspaceSlug, reviewId } }),
			pending: cancelReview.isPending,
		},
	};
}
