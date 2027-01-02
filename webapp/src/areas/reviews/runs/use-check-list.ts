import { skipToken, useInfiniteQuery, useQuery } from "@tanstack/react-query";

import {
	listReviewChecksInfiniteOptions,
	listReviewChecksOptions,
} from "@/api/@tanstack/react-query.gen";
import type { ListReviewChecksData } from "@/api/types.gen";
import {
	pagedListState,
	useEarlierRows,
	usePausedNextPage,
} from "@/runtime/tanstack-query/infinite-list";
import { offsetPageParams } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** The checks of a workspace that the filters keep, page by page. */
export function useCheckList(workspaceSlug: string, query: ListReviewChecksData["query"]) {
	const options = listReviewChecksInfiniteOptions({ path: { workspaceSlug }, query });
	const earlierRows = useEarlierRows(options.queryKey);
	const result = useInfiniteQuery({
		...options,
		...offsetPageParams,
		placeholderData: earlierRows,
	});
	const pausedNextPage = usePausedNextPage(options.queryKey, result.fetchStatus);
	useQueryReadRefusal(options.queryKey, result.isError, result.error);
	return pagedListState(result, (check) => check.id, pausedNextPage);
}

export function useLatestPracticeCheck(workspaceSlug: string, slug: string | undefined) {
	const newestOptions = listReviewChecksOptions({
		path: { workspaceSlug },
		query: { practiceSlug: slug ?? "", size: 1 },
	});
	const newestQuery = useQuery({
		...newestOptions,
		queryFn: slug === undefined ? skipToken : newestOptions.queryFn,
	});
	return {
		newest: newestQuery.data?.content[0],
		loadingCheck: slug !== undefined && newestQuery.isPending,
	};
}
