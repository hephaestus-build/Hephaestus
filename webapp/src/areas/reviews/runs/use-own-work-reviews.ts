import { useInfiniteQuery } from "@tanstack/react-query";

import { listOwnItemReviewsInfiniteOptions } from "@/api/@tanstack/react-query.gen";
import { reviewFeedState } from "@/areas/reviews/runs/reviews";
import { usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { offsetPageParams } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { REVIEW_PAGE_SIZE } from "@/areas/reviews/hooks/use-practice-review-history";

/** The reviews of one piece of the reader's own work, page by page. */
export function useOwnWorkReviews(workspaceSlug: string, itemId: string) {
	const options = listOwnItemReviewsInfiniteOptions({
		path: { workspaceSlug, itemId },
		query: { size: REVIEW_PAGE_SIZE },
	});
	const query = useInfiniteQuery({
		...options,
		...offsetPageParams,
		gcTime: 0,
		staleTime: 0,
	});
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const pausedNextPage = usePausedNextPage(options.queryKey, query.fetchStatus);
	return reviewFeedState(query, pausedNextPage);
}
