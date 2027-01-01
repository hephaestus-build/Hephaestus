import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";

import {
	getSlackInsightsOptions,
	listReadableSlackChannelsOptions,
	listSlackThreadsInfiniteOptions,
} from "@/api/@tanstack/react-query.gen";
import { periodFromSearch, periodUtcDays } from "@/areas/context/queries/activity/activity-period";
import type { WorkSearch } from "@/areas/context/queries/activity/activity-search";
import { readPerConnection } from "@/areas/context/queries/hooks/read-per-connection";
import {
	NO_SLACK_FILTER,
	type SlackFilter,
	slackFilterOf,
	slackFilterSchema,
} from "@/areas/context/queries/slack/slack-filter";
import { ThreadFilters } from "@/areas/context/queries/slack/ThreadFilters";
import { ThreadNumbers } from "@/areas/context/queries/slack/ThreadNumbers";
import { ThreadTable } from "@/areas/context/queries/slack/ThreadTable";
import { useNow } from "@/hooks/use-now";
import { itemLevel } from "@/integrations/levels/level-kinds";
import { WorkLevelLink } from "@/integrations/levels/WorkLevelLink";
import { combineReadFailures, panelState } from "@/lib/panel-state";
import { useSearchPatch } from "@/lib/search-params";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import type { ToolWorkProps } from "./-ToolWork";
import { useImportingTools } from "./-use-importing-tools";
import { useWorkConnections } from "./-use-work-connections";

const SIZE = 20;

/** The same page with these filters of Slack in place of its own. */
function filterLink(next: SlackFilter) {
	return (
		<Link
			to="."
			search={(previous: Record<string, unknown>) => ({
				...previous,
				...NO_SLACK_FILTER,
				...next,
			})}
			resetScroll={false}
		/>
	);
}

/** The threads of Slack under Work: their own filters, their numbers and their list. */
export default function ThreadsWork({ workspaceSlug, search, frame }: ToolWorkProps) {
	const setSearch = useSearchPatch<WorkSearch>();
	const today = new Date(useNow());
	const importing = useImportingTools();
	const connections = useWorkConnections(workspaceSlug) ?? [];
	const queryKeyHashFn = readPerConnection(connections.map(({ sourceKey }) => sourceKey));
	const path = { workspaceSlug };

	const filter = slackFilterSchema.parse(search);
	const listed = {
		...filter,
		...periodUtcDays(periodFromSearch(search), today),
		person: search.view === "yours" ? ["me"] : search.person,
	};

	const threadsOptions = {
		...listSlackThreadsInfiniteOptions({ path, query: { ...listed, size: SIZE } }),
		initialPageParam: { path, query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
	};
	const threads = useInfiniteQuery({ ...threadsOptions, queryKeyHashFn });
	useQueryReadRefusal(threadsOptions.queryKey, threads.isError, threads.error);
	const paused = usePausedNextPage(threadsOptions.queryKey, threads.fetchStatus);

	// The same filter as the list, so the numbers are those of the threads below them.
	const insights = useQuery({
		...getSlackInsightsOptions({ path, query: listed }),
		queryKeyHashFn,
	});
	const channels = useQuery({ ...listReadableSlackChannelsOptions({ path }), queryKeyHashFn });
	const readable = channels.data ?? [];

	const list = infiniteListState(
		threads,
		(pages) => ({
			threads: pages.flatMap(({ content }) => content),
			// Numbers that can miss threads claim no total.
			total: insights.data?.complete === true ? insights.data.threads : undefined,
		}),
		paused,
	);
	// One alert and one Retry for one failure: the list says it, also for the numbers over it.
	const listFailure =
		list.status === "error" ? combineReadFailures([threads, insights]) : undefined;
	return frame({
		filters: (
			<ThreadFilters channels={readable} filter={filter} onChange={(change) => setSearch(change)} />
		),
		insights: !(listFailure && insights.isError) && (
			<ThreadNumbers
				state={panelState(insights, (data) => ({ status: "ready" as const, insights: data }))}
				channels={readable}
				listLink={(query) => filterLink(slackFilterOf(query))}
			/>
		),
		list: (
			<ThreadTable
				state={listFailure ?? list}
				importing={importing}
				itemLink={(id, type) => <WorkLevelLink level={itemLevel(id, type)} />}
				channelLink={(id) => filterLink({ ...filter, channel: [id] })}
			/>
		),
	});
}
