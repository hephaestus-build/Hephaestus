import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";

import { itemLevel } from "@/domain/items/levels/level-kinds";
import { WorkLevelLink } from "@/domain/items/levels/WorkLevelLink";
import { useNow } from "@/lib/hooks/use-now";
import { panelState } from "@/lib/panel-state";
import { useSearchPatch } from "@/lib/search-params";
import {
	slackInsights,
	readableChannels,
	slackThreads,
} from "@/modules/context/integrations/slack/work/slack-thread-cache";
import { ThreadFilters } from "@/modules/context/integrations/slack/work/ThreadFilters";
import { ThreadNumbers } from "@/modules/context/integrations/slack/work/ThreadNumbers";
import { ThreadTable } from "@/modules/context/integrations/slack/work/ThreadTable";
import {
	periodFromSearch,
	periodUtcDays,
} from "@/modules/context/queries/activity/activity-period";
import type { WorkSearch } from "@/modules/context/queries/activity/activity-search";
import { listWithNumbers } from "@/modules/context/queries/work/list-failure";
import { readPerConnection } from "@/modules/context/queries/work/read-per-connection";
import {
	NO_SLACK_FILTER,
	type SlackFilter,
	slackFilterOf,
	slackFilterSchema,
} from "@/modules/context/queries/work/slack-filter";
import type { ToolWorkProps } from "@/modules/context/queries/work/tool-work";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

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
		...slackThreads(workspaceSlug, { ...listed, size: SIZE }),
		initialPageParam: { path, query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
	};
	const threads = useInfiniteQuery({ ...threadsOptions, queryKeyHashFn });
	useQueryReadRefusal(threadsOptions.queryKey, threads.isError, threads.error);
	const paused = usePausedNextPage(threadsOptions.queryKey, threads.fetchStatus);

	// The same filter as the list, so the numbers are those of the threads below them.
	const insights = useQuery({
		...slackInsights(workspaceSlug, listed),
		queryKeyHashFn,
	});
	const channels = useQuery({ ...readableChannels(workspaceSlug), queryKeyHashFn });
	const readable = channels.data ?? [];

	const threadList = infiniteListState(
		threads,
		(pages) => ({
			threads: pages.flatMap(({ content }) => content),
			// Numbers that can miss threads claim no total.
			total: insights.data?.complete === true ? insights.data.threads : undefined,
		}),
		paused,
	);
	const { list, showNumbers } = listWithNumbers(threadList, threads, [insights]);
	return frame({
		filters: (
			<ThreadFilters channels={readable} filter={filter} onChange={(change) => setSearch(change)} />
		),
		insights: showNumbers && (
			<ThreadNumbers
				state={panelState(insights, (data) => ({ status: "ready" as const, insights: data }))}
				channels={readable}
				listLink={(query) => filterLink(slackFilterOf(query))}
			/>
		),
		list: (
			<ThreadTable
				state={list}
				importing={importing}
				itemLink={(id, type) => <WorkLevelLink level={itemLevel(id, type)} />}
				channelLink={(id) => filterLink({ ...filter, channel: [id] })}
			/>
		),
	});
}
