import { hashKey, type QueryKey, useInfiniteQuery, useQuery } from "@tanstack/react-query";

import {
	getWorkCountsOptions,
	listWorkItemsInfiniteOptions,
} from "@/api/@tanstack/react-query.gen";
import type { WorkItemRow } from "@/api/types.gen";
import type { WorkQuestion } from "@/areas/work/work-question";
import type { WorkItem } from "@/areas/work/work-reads";
import type { WorkListProps } from "@/areas/work/WorkList";
import { workTypeOfKey } from "@/integrations/registry";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

const SIZE = 20;

function rowOf(row: WorkItemRow): WorkItem {
	const { id, reference, status, people, openedAt, lastEventAt, waitingSince } = row;
	return {
		id,
		reference,
		tool: reference.origin.provider,
		kind: reference.kind,
		draft: status === "draft",
		labels: [],
		people,
		openedAt,
		lastEventAt,
		reviewRequestedAt: waitingSince,
		reason: waitingSince && "requests",
	};
}

export interface WorkListRequest {
	workspaceSlug: string;
	/** `undefined` reads nothing. */
	question: WorkQuestion | undefined;
	/**
	 * The keys of the connections that the reader sees, in one order. When one leaves the
	 * workspace the list is read again, because a kept answer can hold its work.
	 */
	connections: readonly string[];
}

/** The list of work of a question: its rows, its next page, and the type whose columns it shows. */
export function useWorkList({
	workspaceSlug,
	question,
	connections,
}: WorkListRequest):
	| Pick<WorkListProps, "state" | "onMore" | "loadingMore" | "typeFilter" | "current">
	| undefined {
	const path = { workspaceSlug };
	const queryKeyHashFn = (key: QueryKey) => hashKey([key, connections]);
	const options = {
		...listWorkItemsInfiniteOptions({ path, query: { ...question?.filters, size: SIZE } }),
		initialPageParam: { path, query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
	};
	const read = useInfiniteQuery({
		...options,
		queryKeyHashFn,
		enabled: question !== undefined,
	});
	useQueryReadRefusal(options.queryKey, read.isError, read.error);
	const paused = usePausedNextPage(options.queryKey, read.fetchStatus);
	// Types are never added up, so only the work of one type has a total.
	const [key, ...others] = question?.filters.type ?? [];
	const type = key === undefined || others.length > 0 ? undefined : workTypeOfKey(key);
	const counts = useQuery({
		...getWorkCountsOptions({ path, query: question?.filters }),
		queryKeyHashFn,
		enabled: type !== undefined,
	});
	if (question === undefined) {
		return undefined;
	}
	const total = type && counts.data?.total;
	const state = infiniteListState(
		read,
		(pages) => ({
			page: {
				content: pages.flatMap(({ content }) => content.map((row) => rowOf(row))),
				nextCursor: pages.at(-1)?.nextCursor,
			},
			total,
		}),
		paused,
	);
	const list = {
		typeFilter: type && { tool: type.provider, kind: type.kind },
		current: question.period === undefined,
	};
	return state.status === "ready"
		? { ...list, state, onMore: state.onLoadMore, loadingMore: state.isLoadingMore }
		: { ...list, state };
}
