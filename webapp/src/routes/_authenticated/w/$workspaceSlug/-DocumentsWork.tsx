import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";

import {
	getOutlineInsightsOptions,
	listOutlineDocumentsInfiniteOptions,
	listOutlineReadableCollectionsOptions,
} from "@/api/@tanstack/react-query.gen";
import {
	periodFromSearch,
	periodUtcDays,
	previousPeriodName,
} from "@/areas/work/activity/activity-period";
import type { WorkSearch } from "@/areas/work/activity/activity-search";
import { readPerConnection } from "@/areas/work/hooks/read-per-connection";
import { DocumentFilters } from "@/areas/work/outline/DocumentFilters";
import { DocumentNumbers } from "@/areas/work/outline/DocumentNumbers";
import { DocumentTable } from "@/areas/work/outline/DocumentTable";
import {
	isCurrent,
	NO_OUTLINE_FILTER,
	type OutlineFilter,
	outlineFilterOf,
	outlineFilterSchema,
} from "@/areas/work/outline/outline-filter";
import { useNow } from "@/hooks/use-now";
import { itemLevel } from "@/integrations/levels/level-kinds";
import { WorkLevelLink } from "@/integrations/levels/WorkLevelLink";
import { combineReadFailures } from "@/lib/panel-state";
import { useSearchPatch } from "@/lib/search-params";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import type { ToolWorkProps } from "./-ToolWork";
import { useWorkConnections } from "./-use-work-connections";

const SIZE = 20;

/** The same page with these filters of Outline in place of its own. */
function filterLink(next: OutlineFilter, allTime = false) {
	return (
		<Link
			to="."
			search={(previous: Record<string, unknown>) => ({
				...previous,
				...NO_OUTLINE_FILTER,
				...next,
				...(allTime && { range: "all" as const, from: undefined, to: undefined }),
			})}
			resetScroll={false}
		/>
	);
}

/** The documents of Outline under Work: their own filters, their numbers and their list. */
export default function DocumentsWork({ workspaceSlug, search, frame }: ToolWorkProps) {
	const setSearch = useSearchPatch<WorkSearch>();
	const today = new Date(useNow());
	const connections = useWorkConnections(workspaceSlug) ?? [];
	const queryKeyHashFn = readPerConnection(connections.map(({ sourceKey }) => sourceKey));
	const path = { workspaceSlug };

	const filter = outlineFilterSchema.parse(search);
	const current = isCurrent(filter);
	const period = periodFromSearch(search);
	const days = periodUtcDays(period, today);
	const person = search.view === "yours" ? ["me"] : search.person;
	const scope = { collection: filter.collection, person };
	const listed = { ...scope, ...(current ? filter : days) };

	const documentsOptions = {
		...listOutlineDocumentsInfiniteOptions({ path, query: { ...listed, size: SIZE } }),
		initialPageParam: { path, query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
	};
	const documents = useInfiniteQuery({ ...documentsOptions, queryKeyHashFn });
	useQueryReadRefusal(documentsOptions.queryKey, documents.isError, documents.error);
	const paused = usePausedNextPage(documentsOptions.queryKey, documents.fetchStatus);

	const total = useQuery({ ...getOutlineInsightsOptions({ path, query: listed }), queryKeyHashFn });
	const inPeriod = useQuery({
		...getOutlineInsightsOptions({ path, query: { ...scope, ...days } }),
		queryKeyHashFn,
	});
	// What waits and what went quiet are facts of today, so no period narrows them.
	const now = useQuery({ ...getOutlineInsightsOptions({ path, query: scope }), queryKeyHashFn });
	const collections = useQuery({
		...listOutlineReadableCollectionsOptions({ path }),
		queryKeyHashFn,
	});

	const failure = combineReadFailures([inPeriod, now]);

	const ready =
		inPeriod.data && now.data
			? { status: "ready" as const, period: inPeriod.data, now: now.data }
			: { status: "loading" as const };
	const numbers = failure ?? ready;

	return frame({
		filters: (
			<DocumentFilters
				collections={collections.data ?? []}
				filter={filter}
				onChange={(change) => setSearch(change)}
			/>
		),
		insights: (
			<DocumentNumbers
				state={numbers}
				span={days && { from: new Date(days.from), to: new Date(days.to) }}
				previous={previousPeriodName(period)}
				listLink={(query) => {
					const next = outlineFilterOf(query);
					// A count of all documents names no day, so its list has none either.
					return filterLink(next, !isCurrent(next));
				}}
			/>
		),
		list: (
			<DocumentTable
				state={infiniteListState(
					documents,
					(pages) => ({
						documents: pages.flatMap(({ content }) => content),
						total: total.data?.documents,
					}),
					paused,
				)}
				current={current || days === undefined}
				itemLink={(id, type) => <WorkLevelLink level={itemLevel(id, type)} />}
				collectionLink={(id) => filterLink({ ...filter, collection: [id] })}
			/>
		),
	});
}
