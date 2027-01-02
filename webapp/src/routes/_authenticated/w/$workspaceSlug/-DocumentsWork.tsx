import { useInfiniteQuery, useQueries, useQuery } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";
import { workspaceConnections } from "@/modules/context/connections/connection-cache";
import {
	documentPages,
	documentInsights,
	readableCollections,
} from "@/modules/context/integrations/outline/work/outline-document-cache";
import { syncStatusRead } from "@/modules/context/sync/sync-cache";

import { useWorkspaceAccess } from "@/app/access/use-workspace-access";
import { itemLevel } from "@/domain/items/levels/level-kinds";
import { WorkLevelLink } from "@/domain/items/levels/WorkLevelLink";
import { useNow } from "@/lib/hooks/use-now";
import { combineReadFailures } from "@/lib/panel-state";
import { useSearchPatch } from "@/lib/search-params";
import { useWorkspaceTools } from "@/modules/context/connections/workspace-tools";
import { DocumentFilters } from "@/modules/context/integrations/outline/work/DocumentFilters";
import { DocumentNumbers } from "@/modules/context/integrations/outline/work/DocumentNumbers";
import { DocumentTable } from "@/modules/context/integrations/outline/work/DocumentTable";
import {
	periodFromSearch,
	periodUtcDays,
} from "@/modules/context/queries/activity/activity-period";
import type { WorkSearch } from "@/modules/context/queries/activity/activity-search";
import { listWithNumbers } from "@/modules/context/queries/work/list-failure";
import {
	isCurrent,
	NO_OUTLINE_FILTER,
	type OutlineFilter,
	outlineFilterOf,
	outlineFilterSchema,
} from "@/modules/context/queries/work/outline-filter";
import { readPerConnection } from "@/modules/context/queries/work/read-per-connection";
import type { ToolWorkProps } from "@/modules/context/queries/work/tool-work";
import { toolKey } from "@/modules/context/queries/work/work-address";
import { syncPollInterval } from "@/modules/context/sync/sync-poll";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { useImportingTools } from "./-use-importing-tools";
import { useWorkConnections } from "./-use-work-connections";

const SIZE = 20;

/** The same page with these filters of Outline in place of its own. */
function filterLink(next: OutlineFilter) {
	return (
		<Link
			to="."
			search={(previous: Record<string, unknown>) => ({
				...previous,
				...NO_OUTLINE_FILTER,
				...next,
			})}
			resetScroll={false}
		/>
	);
}

/** Sync jobs are private to admins. Members see only the freshness of tools they can read. */
function useFirstImport(workspaceSlug: string, selected: string, empty: boolean) {
	const { isAdmin, adminWorkspaceSlug } = useWorkspaceAccess();
	const { tools } = useWorkspaceTools();
	const admin = empty && isAdmin && adminWorkspaceSlug === workspaceSlug;
	const connections = useQuery({
		...workspaceConnections(workspaceSlug),
		enabled: admin,
		refetchInterval: admin ? syncPollInterval(false) : false,
	});
	const pending =
		admin && connections.isSuccess
			? connections.data.filter(
					(connection) =>
						toolKey(connection.kind) === selected &&
						connection.state === "ACTIVE" &&
						connection.progress !== undefined &&
						connection.progress.included.total > 0 &&
						connection.progress.lastSuccessfulSyncAt === undefined,
				)
			: [];
	const jobs = useQueries({
		queries: pending.map(({ id }) => ({
			...syncStatusRead({ workspaceSlug, connectionId: id }),
			refetchInterval: syncPollInterval(false),
		})),
	});
	if (!empty) {
		return;
	}
	if (
		jobs.some(
			(job) =>
				job.isSuccess &&
				!job.data.activeJob &&
				!job.data.lastSuccessfulSyncAt &&
				job.data.lastJob?.status === "FAILED",
		) ||
		pending.some(
			(connection) =>
				connection.progress !== undefined &&
				!connection.progress.activeJob &&
				connection.progress.included.errored > 0,
		)
	) {
		return "failed";
	}
	return tools.some(
		(tool) =>
			toolKey(tool.key) === selected &&
			tool.connected === true &&
			tool.importing === false &&
			tool.updatedAt === undefined,
	)
		? "unfinished"
		: undefined;
}

/** The documents of Outline under Work: their own filters, their numbers and their list. */
export default function DocumentsWork({ workspaceSlug, tool, search, frame }: ToolWorkProps) {
	const setSearch = useSearchPatch<WorkSearch>();
	const today = new Date(useNow());
	const importing = useImportingTools();
	const connections = useWorkConnections(workspaceSlug) ?? [];
	const queryKeyHashFn = readPerConnection(connections.map(({ sourceKey }) => sourceKey));
	const path = { workspaceSlug };

	const filter = outlineFilterSchema.parse(search);
	const current = isCurrent(filter);
	const period = periodFromSearch(search);
	const days = periodUtcDays(period, today);
	const person = search.view === "yours" ? ["me"] : search.person;
	const scope = { collection: filter.collection, person };
	const { anytime: _everyDocument, ...facts } = filter;
	const listed = { ...scope, ...(current ? facts : days) };

	const documentsOptions = {
		...documentPages(workspaceSlug, { ...listed, size: SIZE }),
		initialPageParam: { path, query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
	};
	const documents = useInfiniteQuery({ ...documentsOptions, queryKeyHashFn });
	const firstImport = useFirstImport(
		workspaceSlug,
		tool,
		documents.isSuccess &&
			documents.data.pages.every((page) => page.content.length === 0) &&
			!documents.hasNextPage &&
			importing.length === 0,
	);
	useQueryReadRefusal(documentsOptions.queryKey, documents.isError, documents.error);
	const paused = usePausedNextPage(documentsOptions.queryKey, documents.fetchStatus);

	const total = useQuery({ ...documentInsights(workspaceSlug, listed), queryKeyHashFn });
	const inPeriod = useQuery({
		...documentInsights(workspaceSlug, { ...scope, ...days }),
		queryKeyHashFn,
	});
	// What waits and what went quiet are facts of today, so no period narrows them.
	const now = useQuery({ ...documentInsights(workspaceSlug, scope), queryKeyHashFn });
	const collections = useQuery({
		...readableCollections(workspaceSlug),
		queryKeyHashFn,
	});

	const failure = combineReadFailures([inPeriod, now]);

	const ready =
		inPeriod.data && now.data
			? { status: "ready" as const, period: inPeriod.data, now: now.data }
			: { status: "loading" as const };
	const numbers = failure ?? ready;

	const documentList = infiniteListState(
		documents,
		(pages) => ({
			documents: pages.flatMap(({ content }) => content),
			total: total.data?.documents,
		}),
		paused,
	);
	const { list, showNumbers } = listWithNumbers(documentList, documents, [inPeriod, now]);
	return frame({
		filters: (
			<DocumentFilters
				collections={collections.data ?? []}
				filter={filter}
				onChange={(change) => setSearch(change)}
			/>
		),
		insights: showNumbers && (
			<DocumentNumbers
				state={numbers}
				span={{ from: new Date(days.from), to: new Date(days.to) }}
				listLink={(query) => filterLink(outlineFilterOf(query))}
			/>
		),
		list: (
			<DocumentTable
				state={list}
				current={current}
				importing={importing}
				firstImport={firstImport}
				integrationLink={
					firstImport === "failed" ? (
						<Link to="/w/$workspaceSlug/admin/integrations" params={{ workspaceSlug }} />
					) : undefined
				}
				itemLink={(id, type) => <WorkLevelLink level={itemLevel(id, type)} />}
				collectionLink={(id) => filterLink({ ...filter, collection: [id] })}
			/>
		),
	});
}
