import { useInfiniteQuery } from "@tanstack/react-query";

import { listReviewsInfiniteOptions } from "@/api/@tanstack/react-query.gen";
import type { ListReviewsData } from "@/api/types.gen";
import { isActiveReview } from "@/domain/reviews/review-status-defs";
import {
	pagedListState,
	useEarlierRows,
	usePausedNextPage,
} from "@/runtime/tanstack-query/infinite-list";
import { loadedPages, offsetPageParams } from "@/runtime/tanstack-query/list-pages";
import { ACTIVE_POLL_MS, BACKGROUND_POLL_MS } from "@/runtime/tanstack-query/query-defaults";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** The reviews of a workspace that the filters keep, page by page. */
export function useReviewList(workspaceSlug: string, query: ListReviewsData["query"]) {
	const options = listReviewsInfiniteOptions({ path: { workspaceSlug }, query });
	const earlierRows = useEarlierRows(options.queryKey);
	const result = useInfiniteQuery({
		...options,
		...offsetPageParams,
		placeholderData: earlierRows,
		// A review can start while the list is open, also when none of its reviews is active.
		refetchInterval: ({ state }) =>
			loadedPages(state.data).some((page) =>
				page.content.some((review) => isActiveReview(review.status)),
			)
				? ACTIVE_POLL_MS
				: BACKGROUND_POLL_MS,
	});
	const pausedNextPage = usePausedNextPage(options.queryKey, result.fetchStatus);
	useQueryReadRefusal(options.queryKey, result.isError, result.error);
	return pagedListState(result, (review) => review.id, pausedNextPage);
}
