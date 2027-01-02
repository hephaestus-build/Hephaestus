import { useInfiniteQuery, useQuery } from "@tanstack/react-query";

import {
	getWorkCountsOptions,
	listWorkItemsInfiniteOptions,
} from "@/api/@tanstack/react-query.gen";
import { workTypeOfKind } from "@/domain/integrations/registry";
import type { WorkQuestion } from "@/modules/context/queries/work/work-question";
import { itemOfRow } from "@/modules/context/queries/work/work-rows";
import type { WorkListProps } from "@/modules/context/queries/work/WorkList";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { readPerConnection } from "./read-per-connection";

const SIZE = 20;

export interface WorkListRequest {
	workspaceSlug: string;
	/** `undefined` reads nothing. */
	question: WorkQuestion | undefined;
	/** The keys of the connections that the reader sees, in one order. */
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
	const queryKeyHashFn = readPerConnection(connections);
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
	const type = key === undefined || others.length > 0 ? undefined : workTypeOfKind(key);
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
				content: pages.flatMap(({ content }) => content.map((row) => itemOfRow(row))),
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
