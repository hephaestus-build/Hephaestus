import { useInfiniteQuery, useQuery } from "@tanstack/react-query";

import {
	getActivityWorkInfiniteOptions,
	getOwnActivityWorkInfiniteOptions,
	getWorkspaceOptions,
} from "@/api/@tanstack/react-query.gen";
import type { ProviderReference, WorkspaceListItem } from "@/api/types.gen";
import {
	ACTIVITY_CATEGORY_DEFS,
	type ActivityKind,
} from "@/areas/work/activity/activity-kind-defs";
import { type ActivityPeriod, periodQuery } from "@/areas/work/activity/activity-period";
import { activitySelection, activitySources } from "@/areas/work/activity/activity-source";
import { activityWorkPage } from "@/areas/work/person-work";
import { filterText, type WorkQuery } from "@/areas/work/work-address";
import { typeOfKey } from "@/areas/work/work-types";
import type { WorkListProps } from "@/areas/work/WorkList";
import type { PageView } from "@/lib/commands/navigation-entry";
import { ITEM_KIND } from "@/lib/item-kinds";
import { queryLoadState } from "@/lib/panel-state";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/**
 * The list of work of a query, on the activity read of the code tools. That read takes one
 * connection, one team, the events of one type and a period. It takes no status, no place, no
 * other person and no second choice of a filter.
 *
 * This file is the one place that changes when the work reads take a query: `answered` then
 * returns its query, and `useWorkList` gives it to that read unchanged.
 */

/** The events that the activity read counts as work of one type, by the kind of the API. */
const EVENTS = new Map<string, readonly ActivityKind[]>([
	[ITEM_KIND.pullRequest, ACTIVITY_CATEGORY_DEFS["pull-requests"].kinds],
	[ITEM_KIND.issue, ACTIVITY_CATEGORY_DEFS.issues.kinds],
]);

/** What a reader may read: the connections of the workspace, and those of work they submitted. */
export interface WorkSites {
	workspace: Pick<WorkspaceListItem, "activitySources" | "workSources">;
	grants: readonly ProviderReference[];
}

function one<T>(values: readonly T[] | undefined): T | undefined {
	return values?.length === 1 ? values[0] : undefined;
}

/**
 * The part of a query that the activity read answers, as what the read needs, or `undefined`
 * when the query asks for more. A list of a wider query would show work that the query excludes.
 */
export function answered(query: WorkQuery, { workspace, grants }: WorkSites) {
	const type = query.type === undefined ? undefined : typeOfKey(one(query.type) ?? "");
	const events = type && EVENTS.get(type.kind);
	const ofTool = activitySources(workspace.activitySources).filter(
		(source) => source.provider === type?.provider,
	);
	// The read names a tool only by one connection.
	const connection = one(query.connection) ?? (type && one(ofTool)?.sourceKey);
	const selection = activitySelection(workspace.activitySources, connection, undefined, true, [
		...workspace.workSources,
		...grants,
	]);
	const team = one(query.team);
	const asked: WorkQuery = {
		connection: query.connection && connection !== undefined ? [connection] : undefined,
		type: type && events && [type.key],
		team: team === undefined ? undefined : [team],
		// The period of the page answers its days.
		from: query.from,
		to: query.to,
	};
	if (
		filterText(asked) !== filterText(query) ||
		// The read has code work only. An empty list for another tool would say that it has none.
		!selection.readCode ||
		(type !== undefined && selection.selected?.provider !== type.provider) ||
		(connection !== undefined && selection.selected === undefined)
	) {
		return;
	}
	return { type, events, team, selection };
}

const SIZE = 20;

export interface WorkListRequest extends WorkSites {
	workspaceSlug: string;
	/** Whose work: the reader's own, or that of everybody in the workspace. */
	view: PageView;
	query: WorkQuery;
	/** The period of the page. */
	period: ActivityPeriod;
	/** `false` reads nothing, for a page that shows the list only under one type. */
	enabled?: boolean;
}

/**
 * The list of work of a query: its rows, its next page, and the type whose columns it shows. It
 * is `undefined` when the read cannot answer the query: show no list then, never a wider one.
 */
export function useWorkList({
	workspaceSlug,
	view,
	query,
	period,
	enabled: wanted = true,
	...sites
}: WorkListRequest):
	| Pick<WorkListProps, "state" | "onMore" | "loadingMore" | "typeFilter">
	| undefined {
	const own = view === "yours";
	const path = { workspaceSlug };
	const answer = wanted ? answered(query, sites) : undefined;
	const selection = answer?.selection;
	// Only the reader's own list needs to know which connections hold an account of theirs.
	const details = useQuery({
		...getWorkspaceOptions({ path }),
		enabled: own && answer !== undefined,
	});
	const enabled =
		selection?.readCode === true &&
		(!own || (details.data !== undefined && selection.hasOwnCode(details.data)));

	const repo = own ? selection?.repo : selection?.timelineRepo;
	const request = {
		path,
		query: {
			...periodQuery(period),
			team: answer?.team,
			repo: repo && repo.length > 0 ? [...repo] : undefined,
			kinds: answer?.events && [...answer.events],
			size: SIZE,
		},
	};
	const paging = {
		initialPageParam: { path, query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
	};
	const ownOptions = { ...getOwnActivityWorkInfiniteOptions(request), ...paging };
	const allOptions = { ...getActivityWorkInfiniteOptions(request), ...paging };
	const ownRead = useInfiniteQuery({ ...ownOptions, enabled: enabled && own });
	const allRead = useInfiniteQuery({ ...allOptions, enabled: enabled && !own });
	const read = own ? ownRead : allRead;
	const queryKey = own ? ownOptions.queryKey : allOptions.queryKey;
	useQueryReadRefusal(queryKey, read.isError, read.error);
	const paused = usePausedNextPage(queryKey, read.fetchStatus);
	const state = infiniteListState(
		read,
		(pages) => ({
			page: activityWorkPage(
				pages.flatMap((page) => page.content),
				pages.at(-1)?.nextCursor,
			),
		}),
		paused,
	);

	if (answer === undefined) {
		return undefined;
	}
	const typeFilter = answer.type && { tool: answer.type.provider, kind: answer.type.kind };
	const account = own ? queryLoadState(details) : undefined;
	if (account !== undefined && account.status !== "ready") {
		return { state: account, typeFilter };
	}
	if (!enabled) {
		return { state: { status: "ready", page: { content: [] } }, typeFilter };
	}
	return state.status === "ready"
		? { state, onMore: state.onLoadMore, loadingMore: state.isLoadingMore, typeFilter }
		: { state, typeFilter };
}
