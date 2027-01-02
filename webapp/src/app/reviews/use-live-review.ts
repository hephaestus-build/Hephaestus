import { useMyReviewTrace } from "@/areas/evaluation/traces/use-my-review-trace";
import type { LiveReviewAddress } from "@/areas/reviews/runs/live-review/live-review";
import type { LiveReviewRead } from "@/areas/reviews/runs/live-review/LiveReviewContainer";
import { useCancelReview } from "@/areas/reviews/runs/use-cancel-review";
import { useCurrentReview } from "@/areas/reviews/runs/use-current-review";

/** The review and its visible runs. The traces of its runs belong to Evaluation. */
export function useLiveReview({ workspaceSlug, reviewId, own, run }: LiveReviewAddress) {
	const personal = useMyReviewTrace(workspaceSlug, reviewId, own);
	const operational = useCurrentReview(workspaceSlug, reviewId, !own);
	const { query, readAgain } = own ? personal : operational;
	const cancellation = useCancelReview(workspaceSlug, readAgain);
	const review = query.data;
	const runs =
		review === undefined || ("audience" in review && review.audience !== "OPERATIONAL")
			? []
			: review.runs.filter(
					(row) =>
						(run === undefined || run === row.run) &&
						// The steps of a conversation are private. An operational reader never reads them.
						(own || row.kind === "review" || row.kind === "test"),
				);

	return {
		review,
		runs,
		failure: query.isError
			? {
					error: query.error,
					pending: query.isFetching,
					onRetry: () => {
						void query.refetch();
					},
				}
			: undefined,
		absent:
			(query.isError && query.data === undefined) || (review !== undefined && runs.length === 0),
		readAgain,
		personal: personal.query,
		cancellation: {
			pending: cancellation.isPending,
			failed: cancellation.isError,
			run: () => cancellation.mutate(reviewId),
		},
		feedbackAfterReview:
			review && "review" in review
				? review.review.feedbackAfterReview
				: review?.feedbackAfterReview,
	} satisfies LiveReviewRead & Record<"feedbackAfterReview" | "personal", unknown>;
}
