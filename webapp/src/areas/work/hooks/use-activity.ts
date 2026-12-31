import { useQuery } from "@tanstack/react-query";

import {
	getActivityFacetsOptions,
	getActivityPeopleOptions,
	getOwnActivityOptions,
} from "@/api/@tanstack/react-query.gen";
import type { ActivityPeople } from "@/api/types.gen";
import type { ActivityOverviewState } from "@/areas/work/activity/activity-buckets";
import {
	type ActivityPeriod,
	periodQuery,
	previousPeriod,
} from "@/areas/work/activity/activity-period";
import { overviewOf, tallyOf } from "@/areas/work/activity/activity-tally";
import type { ActivityPeopleState } from "@/areas/work/activity/workspace-people";
import { panelState } from "@/lib/panel-state";
import { problemIsRetryable } from "@/lib/problem-detail";
import { keepSameSubject } from "@/runtime/tanstack-query/keep-same-subject";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** What activity counts: the period, and — on Workspace activity — a team and repositories. */
export interface ActivityScope {
	workspaceSlug: string;
	period: ActivityPeriod;
	/** The team's slug; without one, everyone. */
	team?: string;
	/** Repositories by full path; without any, every repository. */
	repo?: readonly string[];
}

/** Off while whose activity it is, is not known yet. */
interface ActivityRequest extends ActivityScope {
	enabled?: boolean;
}

function scopeQuery({ period, team, repo }: ActivityScope) {
	return { ...periodQuery(period), team, repo: repo && repo.length > 0 ? [...repo] : undefined };
}

/**
 * Everyone who contributed in the scope, in one response the table sorts in the browser. While
 * another period loads, the previous period's people stand in, marked stale. A failed refresh that
 * can be retried keeps this scope's people, with the failure beside them; a refused one does not.
 */
export function useActivityPeople({
	enabled = true,
	...scope
}: ActivityRequest): ActivityPeopleState {
	const { workspaceSlug, team, repo } = scope;
	const options = getActivityPeopleOptions({ path: { workspaceSlug }, query: scopeQuery(scope) });
	const query = useQuery({
		...options,
		placeholderData: keepSameSubject({ workspaceSlug, team, repo }),
		enabled,
	});
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const ready = (people: ActivityPeople) => ({
		status: "ready" as const,
		people,
		stale: query.isPlaceholderData,
	});
	if (query.isRefetchError && problemIsRetryable(query.error)) {
		return {
			...ready(query.data),
			refreshFailure: {
				error: query.error,
				pending: query.isFetching,
				onRetry: () => {
					void query.refetch();
				},
			},
		};
	}
	return panelState(query, ready);
}

/**
 * The teams and repositories the scope picks from, which no scope changes. While another scope
 * loads, the previous one's stand in, so a picker keeps its options. They come from the people
 * query's cache entry when it has one; otherwise, as on a cold timeline, from the facets alone, so
 * nobody is counted only to fill a picker.
 */
export function useActivityFacets(
	{ enabled = true, ...scope }: ActivityRequest,
	noCodeSources: boolean,
) {
	const { workspaceSlug } = scope;
	const people = useQuery({
		...getActivityPeopleOptions({ path: { workspaceSlug }, query: scopeQuery(scope) }),
		placeholderData: (previous, previousQuery) =>
			previousQuery?.queryKey[0].path.workspaceSlug === workspaceSlug ? previous : undefined,
		select: ({ teams, repositories }: ActivityPeople) => ({ teams, repositories }),
		enabled,
	});
	const facetsOptions = getActivityFacetsOptions({ path: { workspaceSlug } });
	const facets = useQuery({
		...facetsOptions,
		enabled: !noCodeSources && !enabled && people.data === undefined,
	});
	useQueryReadRefusal(facetsOptions.queryKey, facets.isError, facets.error);
	const query = enabled || people.data !== undefined ? people : facets;
	// A failed refresh that can be retried keeps the options beside its failure; a refused one does
	// not, even before its cache entry is evicted.
	const readable = !query.isError || (query.isRefetchError && problemIsRetryable(query.error));
	return {
		data: readable ? query.data : undefined,
		error:
			!noCodeSources && !enabled && query.isError
				? {
						error: query.error,
						pending: query.isFetching,
						onRetry: () => {
							void query.refetch();
						},
					}
				: undefined,
	};
}

/**
 * The reader's own activity in the scope, by week, kind and repository, and — once it is in — the
 * period of the same length before it, which the figures are set against. The earlier period never
 * holds up the first: while it loads or if it fails, the figures go without a comparison.
 */
export function useOwnActivity({
	enabled = true,
	...scope
}: ActivityRequest): ActivityOverviewState {
	const { workspaceSlug, team, repo, period } = scope;
	const path = { workspaceSlug };
	const query = useQuery({
		...getOwnActivityOptions({ path, query: scopeQuery(scope) }),
		enabled,
		placeholderData: keepSameSubject({ workspaceSlug, team, repo }),
	});
	const current = query.isPlaceholderData ? undefined : query.data;
	const before = current && previousPeriod(period, current);
	const earlier = useQuery({
		...getOwnActivityOptions({ path, query: { ...scopeQuery(scope), ...before?.query } }),
		enabled: enabled && before !== undefined,
	});
	if (!enabled) {
		return { status: "loading" };
	}
	return panelState(query, (data) =>
		query.isPlaceholderData
			? { status: "ready" as const, overview: overviewOf(data), stale: true as const }
			: {
					status: "ready" as const,
					overview: overviewOf(data),
					stale: false as const,
					span: { from: data.from, to: data.to },
					previous:
						before && earlier.data
							? { tally: tallyOf(earlier.data.counts, earlier.data.breakdown), name: before.name }
							: undefined,
				},
	);
}
