import { useQuery } from "@tanstack/react-query";
import { listEvaluationTraceCallsOptions } from "@/api/@tanstack/react-query.gen";
import type { ReviewDetail } from "@/api/types.gen";
import { isActiveReview } from "@/domain/reviews/review-status-defs";
import { useInvalidateOnSettle } from "@/lib/hooks/use-invalidate-on-settle";
import { lastReadState } from "@/lib/panel-state";
import { ACTIVE_POLL_MS, retryQuery } from "@/runtime/tanstack-query/query-defaults";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export function useReviewTrace(
	workspaceSlug: string,
	reviewId: string,
	review: ReviewDetail | undefined,
) {
	const callsOptions = listEvaluationTraceCallsOptions({ path: { workspaceSlug, reviewId } });
	const callsQuery = useQuery({
		...callsOptions,
		retry: retryQuery,
		refetchInterval: review !== undefined && isActiveReview(review.status) ? ACTIVE_POLL_MS : false,
	});
	useQueryReadRefusal(callsOptions.queryKey, callsQuery.isError, callsQuery.error);
	// Content can end while the review is open. The parts read before that end must not outlive it.
	const contentShown = review?.contentState === "SHOWN";
	useInvalidateOnSettle(reviewId, contentShown, [callsOptions.queryKey]);

	// The journal can finish between polls. Read the final calls when the review ends.
	useInvalidateOnSettle(reviewId, review !== undefined && isActiveReview(review.status), [
		callsOptions.queryKey,
	]);
	return {
		callsQuery,
		calls: lastReadState(callsQuery, (journal) => {
			const reviewContent = review?.contentState;
			if (journal.reviewId !== reviewId) {
				return { status: "loading" as const };
			}
			return {
				status: "ready" as const,
				journal:
					reviewContent !== undefined && reviewContent !== "SHOWN"
						? { ...journal, contentState: reviewContent, calls: [], workflows: [] }
						: journal,
			};
		}),
	};
}
