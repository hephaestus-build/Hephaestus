import { useInfiniteQuery } from "@tanstack/react-query";

import { listReviewItemsInfiniteOptions } from "@/api/@tanstack/react-query.gen";
import { pagedListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { offsetPageParams } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** The repositories whose work a review of this workspace can check, page by page. */
export function useReviewedRepositories(workspaceSlug: string, pageSize: number) {
	const options = listReviewItemsInfiniteOptions({
		path: { workspaceSlug },
		query: { itemKind: "repository", size: pageSize },
	});
	const result = useInfiniteQuery({ ...options, ...offsetPageParams });
	useQueryReadRefusal(options.queryKey, result.isError, result.error);
	const pausedNextPage = usePausedNextPage(options.queryKey, result.fetchStatus);
	return pagedListState(result, (repository) => repository.id, pausedNextPage);
}
