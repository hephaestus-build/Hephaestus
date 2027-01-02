import { skipToken, useQuery } from "@tanstack/react-query";
import { listReviewFeedbackOptions } from "@/api/@tanstack/react-query.gen";
import type { ReviewDetail } from "@/api/types.gen";
import { isActiveReview } from "@/domain/reviews/review-status-defs";
import { useInvalidateOnSettle } from "@/lib/hooks/use-invalidate-on-settle";
import { nothingPostedReason } from "@/modules/mentoring/conversations/feedback/delivery/withholding-defs";
import { feedbackSentence } from "@/modules/reviews/runs/shared/feedback-after-review";
import { retryQuery } from "@/runtime/tanstack-query/query-defaults";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** What became of the feedback of one review for the work, or why nothing was posted there. */
export function useWorkFeedback(
	workspaceSlug: string,
	reviewId: string,
	review: ReviewDetail | undefined,
): string | undefined {
	const options = listReviewFeedbackOptions({
		path: { workspaceSlug },
		query: { reviewId, destination: ["ON_WORK"], size: 100 },
	});
	const query = useQuery({
		...options,
		queryFn: (review?.feedback.withheld ?? 0) > 0 ? options.queryFn : skipToken,
		retry: retryQuery,
	});
	// The last state can predate the final checks, so read it again when the review ends.
	useInvalidateOnSettle(reviewId, review !== undefined && isActiveReview(review.status), [
		options.queryKey,
	]);
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	// The sentence speaks for all of the feedback, so a page that does not hold all of it says nothing.
	const nothingPosted =
		review?.contentState === "SHOWN" && query.data?.totalPages === 1
			? nothingPostedReason(query.data.content)
			: undefined;
	return feedbackSentence(review?.feedbackAfterReview, "work", nothingPosted);
}
