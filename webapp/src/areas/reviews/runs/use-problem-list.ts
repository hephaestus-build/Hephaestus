import { useInfiniteQuery } from "@tanstack/react-query";

import { listReviewProblemsInfiniteOptions } from "@/api/@tanstack/react-query.gen";
import type { ListReviewProblemsData } from "@/api/types.gen";
import {
	pagedListState,
	useEarlierRows,
	usePausedNextPage,
} from "@/runtime/tanstack-query/infinite-list";
import { offsetPageParams } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** The problems of a workspace that the filters keep, page by page. */
export function useProblemList(workspaceSlug: string, query: ListReviewProblemsData["query"]) {
	const options = listReviewProblemsInfiniteOptions({ path: { workspaceSlug }, query });
	const earlierRows = useEarlierRows(options.queryKey);
	const result = useInfiniteQuery({
		...options,
		...offsetPageParams,
		placeholderData: earlierRows,
	});
	const pausedNextPage = usePausedNextPage(options.queryKey, result.fetchStatus);
	useQueryReadRefusal(options.queryKey, result.isError, result.error);
	return pagedListState(result, (problem) => problem.id, pausedNextPage);
}
