import { useInfiniteQuery, useQuery } from "@tanstack/react-query";

import {
	getPublicActivityPersonOptions,
	getPublicActivityPersonWorkInfiniteOptions,
} from "@tumaet/hephaestus-ui/query/@tanstack/react-query.gen";
import type { ActivityKind } from "@/components/activity/activity-kind-defs";
import { type ActivityPeriod, periodQuery } from "@/components/activity/activity-period";
import type { ActivityWorkLogState } from "@/components/activity/ActivityWorkLog";
import type { PublicPersonActivityState } from "@/components/activity/public-person-activity";
import { panelState, readRetry } from "@/components/common/panel-state";
import { queryErrorIsRetryable } from "@/components/common/QueryErrorAlert";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

interface PublicPersonScope {
	workspaceSlug: string;
	login: string | undefined;
	period: ActivityPeriod;
	repo: readonly string[];
	enabled: boolean;
}

/** Published person data never uses a member read or a previous person's cached response. */
export function usePublicPersonActivity(scope: PublicPersonScope): PublicPersonActivityState {
	const { workspaceSlug, login, period, repo, enabled } = scope;
	const options = getPublicActivityPersonOptions({
		path: { slug: workspaceSlug, login: login ?? "" },
		query: { ...periodQuery(period), repo: repo.length > 0 ? [...repo] : undefined },
	});
	const query = useQuery({ ...options, enabled: enabled && login !== undefined, gcTime: 0 });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	if (!enabled || login === undefined) {
		return { status: "loading", seedAllowed: false };
	}
	return {
		...panelState(query, (person) => ({ status: "ready" as const, person, stale: false })),
		seedAllowed: !query.isFetched,
	};
}

/** Independent paging retains no refused public rows on a later failed refresh. */
export function usePublicPersonWork({
	kinds,
	...scope
}: PublicPersonScope & { kinds?: readonly ActivityKind[] }): ActivityWorkLogState {
	const { workspaceSlug, login, period, repo, enabled } = scope;
	const path = { slug: workspaceSlug, login: login ?? "" };
	const options = getPublicActivityPersonWorkInfiniteOptions({
		path,
		query: {
			...periodQuery(period),
			repo: repo.length > 0 ? [...repo] : undefined,
			kinds: kinds && [...kinds],
			size: 30,
		},
	});
	const query = useInfiniteQuery({
		...options,
		initialPageParam: { path, query: { cursor: undefined } },
		getNextPageParam: (last) => last.nextCursor,
		enabled: enabled && login !== undefined,
		gcTime: 0,
	});
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const pausedNextPage = usePausedNextPage(options.queryKey, query.fetchStatus);
	if (!enabled || login === undefined) {
		return { status: "loading" };
	}
	if (query.isError && (!query.isFetchNextPageError || !queryErrorIsRetryable(query.error))) {
		return { status: "error", error: query.error, ...readRetry(query) };
	}
	return infiniteListState(
		query,
		(pages) => ({
			items: pages.flatMap((page) => page.content),
			stale: false,
		}),
		pausedNextPage,
	);
}
