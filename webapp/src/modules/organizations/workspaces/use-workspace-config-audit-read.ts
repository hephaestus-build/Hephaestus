import { hashKey, useInfiniteQuery, useQuery } from "@tanstack/react-query";

import {
	countWorkspaceConfigAuditEventsOptions,
	listWorkspaceConfigAuditEventsInfiniteOptions,
} from "@/api/@tanstack/react-query.gen";
import type { CountWorkspaceConfigAuditEventsData } from "@/api/types.gen";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

const PAGE_SIZE = 50;

/** One workspace's settings changes that match `filters`. */
export function useWorkspaceConfigAuditRead(
	workspaceSlug: string,
	filters: CountWorkspaceConfigAuditEventsData["query"],
) {
	const listOptions = listWorkspaceConfigAuditEventsInfiniteOptions({
		path: { workspaceSlug },
		query: { size: PAGE_SIZE, ...filters },
	});
	const listQuery = useInfiniteQuery({
		...listOptions,
		initialPageParam: { path: { workspaceSlug }, query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
	});
	useQueryReadRefusal(listOptions.queryKey, listQuery.isError, listQuery.error);
	const countOptions = countWorkspaceConfigAuditEventsOptions({
		path: { workspaceSlug },
		query: filters,
	});
	const countQuery = useQuery(countOptions);
	useQueryReadRefusal(countOptions.queryKey, countQuery.isError, countQuery.error);
	return {
		list: infiniteListState(
			listQuery,
			(pages) => ({ rows: pages.flatMap((page) => page.content) }),
			usePausedNextPage(listOptions.queryKey, listQuery.fetchStatus),
		),
		total: countQuery.data?.total,
		read: hashKey(listOptions.queryKey),
	};
}
