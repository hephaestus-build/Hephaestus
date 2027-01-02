import { skipToken, useQuery, useQueryClient } from "@tanstack/react-query";

import { getReviewOptions } from "@/api/@tanstack/react-query.gen";

import { isActiveReview } from "@/domain/reviews/review-status-defs";
import { ACTIVE_POLL_MS } from "@/runtime/tanstack-query/query-defaults";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** One review of the workspace as it is now, for the page that shows it live. */
export function useCurrentReview(workspaceSlug: string, reviewId: string, enabled: boolean) {
	const client = useQueryClient();
	const options = getReviewOptions({ path: { workspaceSlug, reviewId } });
	return {
		query: useQuery({ ...options, gcTime: 0, staleTime: 0, retry: false, enabled }),
		readAgain: async () => client.invalidateQueries({ queryKey: options.queryKey }),
	};
}

/** Follow a selected review until it stops and clear its content if access ends. */
export function useReviewWhileActive(workspaceSlug: string, reviewId: string | undefined) {
	const reviewOptions = getReviewOptions({ path: { workspaceSlug, reviewId: reviewId ?? "" } });
	const reviewQuery = useQuery({
		...reviewOptions,
		queryFn: reviewId === undefined ? skipToken : reviewOptions.queryFn,
		refetchInterval: ({ state }) =>
			state.data !== undefined && isActiveReview(state.data.status) ? ACTIVE_POLL_MS : false,
	});
	useQueryReadRefusal(reviewOptions.queryKey, reviewQuery.isError, reviewQuery.error);
	return reviewQuery;
}
