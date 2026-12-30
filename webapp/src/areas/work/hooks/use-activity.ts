import {
	hashKey,
	skipToken,
	useInfiniteQuery,
	useQueries,
	useQuery,
	useQueryClient,
} from "@tanstack/react-query";
import { useEffect, useState } from "react";

import {
	getWorkItemOptions,
	getActivityFacetsOptions,
	getActivityPeopleOptions,
	getActivityPeopleQueryKey,
	getActivityPersonQueryKey,
	getActivityPersonWorkInfiniteQueryKey,
	getActivityPersonWorkListQueryKey,
	getActivityWorkInfiniteQueryKey,
	getActivityWorkListQueryKey,
	getOpenWorkOptions,
	getWorkspaceSyncProgressOptions,
	getOwnActivityQueryKey,
	getSourceActivityInfiniteQueryKey,
	getSourceActivityQueryKey,
	getOwnActivityWorkInfiniteQueryKey,
	getOwnActivityWorkListQueryKey,
} from "@/api/@tanstack/react-query.gen";
import {
	getActivityPerson,
	getOwnActivity,
	getActivityPersonWork,
	getActivityPersonWorkList,
	getSourceActivity,
	getOwnActivityWork,
	getOwnActivityWorkList,
	getActivityWork,
	getActivityWorkList,
} from "@/api/sdk.gen";
import type {
	VisibleReference,
	ActivityWork,
	ActivityPeople,
	ActivityWorkList,
	GetSourceActivityResponse,
} from "@/api/types.gen";
import type { ActivityOverviewState } from "@/areas/work/activity/activity-buckets";
import { activityKind, type ActivityKind } from "@/areas/work/activity/activity-kind-defs";
import {
	type ActivityPeriod,
	periodDays,
	periodQuery,
	previousPeriod,
} from "@/areas/work/activity/activity-period";
import { overviewOf, tallyOf } from "@/areas/work/activity/activity-tally";
import type { ActivityPeopleState } from "@/areas/work/activity/ActivityPeopleTable";
import type { MemberWorkLogState } from "@/areas/work/activity/ActivityWorkLog";
import type { CopyWorkActionProps, WorkCopyState } from "@/areas/work/activity/CopyWorkAction";
import type { OpenWorkState } from "@/areas/work/activity/OpenWorkSections";
import {
	SOURCE_COPY_SIZE,
	copyCount,
	sourceActivityMarkdown,
	workLogMarkdown,
} from "@/areas/work/activity/work-log-markdown";
import { refKey } from "@/integrations/items/ladder";
import { copyRichText } from "@/lib/clipboard";
import { browserTimeZone } from "@/lib/dates";
import { isAvailableReference } from "@/lib/item-reference";
import { panelState } from "@/lib/panel-state";
import { problemIsRetryable } from "@/lib/problem-detail";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { keepSameSubject } from "@/runtime/tanstack-query/keep-same-subject";
import { loadedPages } from "@/runtime/tanstack-query/list-pages";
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

/** Off while whose activity it is, is not known yet, or while the level that shows it is closed. */
interface ActivityRequest extends ActivityScope {
	enabled?: boolean;
}

/** The page size the timeline reads a page at a time; the server's own default. */
const WORK_PAGE_SIZE = 30;

const firstCursor: string | undefined = undefined;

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
 * One person's activity in the scope, by week, kind and repository, and — once it is in — the
 * period of the same length before it, which the figures are set against. The earlier period never
 * holds up the first: while it loads or if it fails, the figures go without a comparison.
 */
export function useActivityPerson({
	userId,
	own = false,
	enabled = true,
	...scope
}: ActivityRequest &
	(
		| { own: true; userId?: never }
		| { own?: false; userId: number | undefined }
	)): ActivityOverviewState {
	const { workspaceSlug, team, repo, period } = scope;
	const optionsFor = (query: ReturnType<typeof scopeQuery>) => {
		if (!own && userId !== undefined) {
			const request = { path: { workspaceSlug, userId }, query };
			return {
				queryKey: getActivityPersonQueryKey(request),
				queryFn: async ({ signal }: { signal: AbortSignal }) => {
					const { data } = await getActivityPerson({ ...request, signal, throwOnError: true });
					return data;
				},
			};
		}
		const request = { path: { workspaceSlug }, query };
		return {
			queryKey: getOwnActivityQueryKey(request),
			queryFn: async ({ signal }: { signal: AbortSignal }) => {
				const { data } = await getOwnActivity({ ...request, signal, throwOnError: true });
				return data;
			},
		};
	};
	const subjectKnown = own || userId !== undefined;
	const options = optionsFor(scopeQuery(scope));
	const query = useQuery({
		...options,
		queryFn: subjectKnown ? options.queryFn : skipToken,
		enabled,
		placeholderData: keepSameSubject({ workspaceSlug, userId, team, repo }),
	});
	const current = query.isPlaceholderData ? undefined : query.data;
	const before = current && previousPeriod(period, current);
	const earlierOptions = optionsFor({ ...scopeQuery(scope), ...before?.query });
	const earlier = useQuery({
		...earlierOptions,
		queryFn: subjectKnown ? earlierOptions.queryFn : skipToken,
		enabled: enabled && before !== undefined,
	});
	if (!enabled || !subjectKnown) {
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

/** Open work is now, not a period, so it reads nothing until it knows whose it is. */
export function useOpenWork({
	workspaceSlug,
	source,
	enabled,
}: {
	workspaceSlug: string;
	source?: string;
	enabled: boolean;
}): OpenWorkState {
	const options = getOpenWorkOptions({
		path: { workspaceSlug },
		...(source === undefined ? {} : { query: { source } }),
	});
	const query = useQuery({
		...options,
		enabled,
	});
	if (!enabled) {
		return { status: "loading" };
	}
	return panelState(query, (openWork) => ({ status: "ready" as const, openWork }));
}

type ActivityWorkRequest = ActivityRequest &
	(
		| { own: true; workspace?: never; userId?: never }
		| { own?: false; workspace: true; userId?: never }
		| { own?: false; workspace?: false; userId: number | undefined }
	) & {
		kinds?: readonly ActivityKind[];
		/** How a copy of the timeline reads: its heading's words before the period. */
		copy: {
			/** Whose work, and of which category: "Reviews · Ada Lovelace". */
			title: string;
			/** Several people's timeline, whose copied lines say whose work each was. */
			people: boolean;
		};
	};

const SYNC_PROGRESS_POLL_MS = 30_000;

/**
 * Whether a sync is running. A failed read says no, which is what the page said without this fact.
 * Live sync events reach administrators only, so while a sync runs, and once when it ends, this reads
 * the lists again: work appears for everyone without a reload.
 */
export function useWorkspaceSyncing(workspaceSlug: string, enabled: boolean): boolean {
	const queryClient = useQueryClient();
	const { data } = useQuery({
		...getWorkspaceSyncProgressOptions({ path: { workspaceSlug } }),
		enabled,
		refetchInterval: (query) =>
			query.state.data?.syncing === true ? SYNC_PROGRESS_POLL_MS : false,
	});
	const syncing = enabled && data?.syncing === true;
	useEffect(() => {
		if (!syncing) {
			return;
		}
		const refresh = () => {
			const path = { workspaceSlug };
			for (const queryKey of [
				getOwnActivityWorkInfiniteQueryKey({ path }),
				getActivityWorkInfiniteQueryKey({ path }),
				getActivityPeopleQueryKey({ path }),
			]) {
				void queryClient.invalidateQueries({ queryKey });
			}
		};
		const timer = setInterval(refresh, SYNC_PROGRESS_POLL_MS);
		return () => {
			clearInterval(timer);
			refresh();
		};
	}, [syncing, queryClient, workspaceSlug]);
	return syncing;
}

function sourceFilter(work: ActivityWorkRequest, source?: string) {
	return { ...periodQuery(work.period), own: work.own === true, source, team: work.team };
}

/** Read the selected scope again on open. The preview and the clipboard use the same response. */
function useWorkCopy(
	{
		userId,
		own = false,
		workspace = false,
		kinds,
		copy,
		enabled = true,
		...scope
	}: ActivityWorkRequest,
	combined?: ReturnType<typeof sourceFilter>,
): CopyWorkActionProps {
	const { workspaceSlug, period } = scope;
	const [openFor, setOpenFor] = useState<string>();
	const subjectKnown = own || workspace || userId !== undefined;
	const query = { ...scopeQuery(scope), kinds: kinds && [...kinds] };
	const options = (() => {
		if (combined) {
			const request = { path: { workspaceSlug }, query: { ...combined, size: SOURCE_COPY_SIZE } };
			return {
				queryKey: getSourceActivityQueryKey(request),
				queryFn: async ({ signal }: { signal: AbortSignal }) => {
					const { data } = await getSourceActivity({ ...request, signal, throwOnError: true });
					return data;
				},
			};
		}
		if (userId !== undefined) {
			const request = { path: { workspaceSlug, userId }, query };
			return {
				queryKey: getActivityPersonWorkListQueryKey(request),
				queryFn: async ({ signal }: { signal: AbortSignal }) => {
					const { data } = await getActivityPersonWorkList({
						...request,
						signal,
						throwOnError: true,
					});
					return data;
				},
			};
		}
		const request = { path: { workspaceSlug }, query };
		if (workspace) {
			return {
				queryKey: getActivityWorkListQueryKey(request),
				queryFn: async ({ signal }: { signal: AbortSignal }) => {
					const { data } = await getActivityWorkList({ ...request, signal, throwOnError: true });
					return data;
				},
			};
		}
		return {
			queryKey: getOwnActivityWorkListQueryKey(request),
			queryFn: async ({ signal }: { signal: AbortSignal }) => {
				const { data } = await getOwnActivityWorkList({ ...request, signal, throwOnError: true });
				return data;
			},
		};
	})();
	const subject = enabled && subjectKnown ? hashKey(options.queryKey) : undefined;
	// Back closes or changes the level under an open dialog. The next level starts with it closed.
	if (openFor !== undefined && openFor !== subject) {
		setOpenFor(undefined);
	}
	const open = openFor !== undefined && openFor === subject;
	const list = useQuery<ActivityWorkList | GetSourceActivityResponse>({
		...options,
		enabled: open,
		gcTime: 0,
		staleTime: 0,
		refetchOnWindowFocus: false,
	});
	useQueryReadRefusal(options.queryKey, list.isError, list.error);
	return {
		open,
		onOpenChange: (next) => setOpenFor(next ? subject : undefined),
		state: panelState(list, (data): WorkCopyState => {
			if (list.fetchStatus !== "idle") {
				return { status: "loading" };
			}
			const format = {
				title: `${copy.title}, ${periodDays(period, "to" in data ? data.to : new Date(list.dataUpdatedAt))}`,
				people: copy.people,
				timeZone: browserTimeZone(),
			};
			if (!("tooLong" in data)) {
				return { status: "ready", copy: sourceActivityMarkdown(data, format) };
			}
			if (data.tooLong) {
				return { status: "tooLong" };
			}
			return {
				status: "ready",
				copy: workLogMarkdown(data.content, {
					...format,
					coverage: data.coverage,
				}),
			};
		}),
		onCopy: (content) => {
			void copyRichText(content, `Copied ${copyCount(content)}`).then((copied) => {
				if (copied) {
					setOpenFor(undefined);
				}
			});
		},
	};
}

/** One cursor orders work across all permitted tools. Code rows carry their native activity facts. */
function useSourceActivity({
	workspaceSlug,
	period,
	combined,
	copy,
	enabled,
}: Pick<ActivityScope, "workspaceSlug" | "period"> & {
	combined: ReturnType<typeof sourceFilter>;
	copy: CopyWorkActionProps;
	enabled: boolean;
}): MemberWorkLogState | undefined {
	const path = { workspaceSlug };
	const filter = { ...combined, size: WORK_PAGE_SIZE };
	const queryKey = getSourceActivityInfiniteQueryKey({ path, query: filter });
	const query = useInfiniteQuery({
		// Revoking a channel or disconnecting a source can erase work while this page is closed.
		gcTime: 0,
		staleTime: 0,
		queryKey,
		queryFn: async ({ pageParam, signal }) => {
			const { data } = await getSourceActivity({
				path,
				query: { ...filter, cursor: pageParam },
				signal,
				throwOnError: true,
			});
			return data;
		},
		enabled,
		initialPageParam: firstCursor,
		getNextPageParam: (last) => last.nextCursor,
	});
	useQueryReadRefusal(queryKey, query.isError, query.error);
	const paused = usePausedNextPage(queryKey, query.fetchStatus);
	if (!enabled) {
		return undefined;
	}
	return infiniteListState(
		query,
		(pages) => ({
			period,
			workspaceSlug,
			copy,
			items: pages.flatMap((page) =>
				page.content.flatMap((item) => {
					const { scm, occurrences, itemId, outcome, hasLinkedWork } = item;
					if (!scm || !isAvailableReference(item.reference)) {
						return [];
					}
					const latest = occurrences.find(
						(event) =>
							event.occurredAt.getTime() === scm.lastOccurredAt.getTime() &&
							event.kind === scm.occurrences[0]?.kind,
					);
					return [
						{ ...scm, activity: item, itemId, outcome, hasLinkedWork, latestActor: latest?.actor },
					];
				}),
			),
			sourceItems: pages.flatMap((page) =>
				page.content.flatMap((item) => {
					const latest = item.occurrences[0];
					return !item.scm && latest && isAvailableReference(item.reference)
						? [{ ...item, lastOccurredAt: latest.occurredAt }]
						: [];
				}),
			),
			stale: false,
		}),
		paused,
	);
}

/** Activity credits a merge or closure to the author. Only item history identifies who did it. */
function useLatestActors(workspaceSlug: string, items: ActivityWork[]) {
	const targets = items.flatMap((item) => {
		const [latest] = item.occurrences;
		const reference = item.work?.reference;
		if (!latest || item.itemId === undefined || !isAvailableReference(reference)) {
			return [];
		}
		const def = activityKind(latest.kind);
		return "credit" in def && def.credit === "author"
			? [{ itemId: item.itemId, latest, reference }]
			: [];
	});
	const details = useQueries({
		queries: targets.map(({ itemId }) => ({
			...getWorkItemOptions({ path: { workspaceSlug, itemId } }),
			retry: false,
			staleTime: 0,
			gcTime: 0,
		})),
	});
	const actors = new Map<string, VisibleReference>();
	for (const [index, { itemId, latest, reference }] of targets.entries()) {
		const result = details[index];
		if (result?.isSuccess !== true || result.isFetching) {
			continue;
		}
		const { item, history } = result.data;
		if (
			item.id !== itemId ||
			!isAvailableReference(item.reference) ||
			refKey(item.reference) !== refKey(reference)
		) {
			continue;
		}
		const events = history.filter(
			(event) =>
				event.kind === latest.kind && event.occurredAt.getTime() === latest.occurredAt.getTime(),
		);
		const actor = events.length === 1 ? events[0]?.actor : undefined;
		if (isAvailableReference(actor) && actor.origin.sourceKey === reference.origin.sourceKey) {
			actors.set(itemId, actor);
		}
	}
	return actors;
}

/** The timeline, one piece of work per row, newest first, a page at a time, and its copy as text. */
export function useActivityWork(work: ActivityWorkRequest): MemberWorkLogState {
	const copy = useWorkCopy(work);
	return useCodeActivity(work, copy);
}

/** The preview uses the same filters as the timeline, including for members without a code account. */
export function useMemberTimeline(
	work: ActivityWorkRequest,
	mixed: boolean,
	source: string | undefined,
	ready: boolean,
) {
	const combined = sourceFilter(work, source);
	const copy = useWorkCopy(
		mixed ? { ...work, enabled: ready } : work,
		mixed ? combined : undefined,
	);
	const code = useCodeActivity({ ...work, enabled: !mixed && work.enabled !== false }, copy);
	const history = useSourceActivity({
		workspaceSlug: work.workspaceSlug,
		period: work.period,
		combined,
		enabled: mixed && ready,
		copy,
	});
	return history ?? code;
}

function useCodeActivity(work: ActivityWorkRequest, copy: CopyWorkActionProps): MemberWorkLogState {
	const { userId, own = false, workspace = false, kinds } = work;
	const enabled = work.enabled !== false;
	const { workspaceSlug, team, repo } = work;

	const filter = { ...scopeQuery(work), kinds: kinds && [...kinds] };
	const path = { workspaceSlug, ...(userId === undefined ? {} : { userId }) };
	const request = { path, query: { ...filter, size: WORK_PAGE_SIZE } };
	const subjectKnown = own || workspace || userId !== undefined;
	const reader = (() => {
		if (own || !subjectKnown) {
			return {
				infiniteKey: getOwnActivityWorkInfiniteQueryKey(request),
				read: async (query: typeof request.query & { cursor?: string }, signal?: AbortSignal) =>
					getOwnActivityWork({ path, query, signal, throwOnError: true }),
			};
		}
		if (userId !== undefined) {
			const personPath = { workspaceSlug, userId };
			return {
				infiniteKey: getActivityPersonWorkInfiniteQueryKey({ ...request, path: personPath }),
				read: async (query: typeof request.query & { cursor?: string }, signal?: AbortSignal) =>
					getActivityPersonWork({ path: personPath, query, signal, throwOnError: true }),
			};
		}
		return {
			infiniteKey: getActivityWorkInfiniteQueryKey(request),
			read: async (query: typeof request.query & { cursor?: string }, signal?: AbortSignal) =>
				getActivityWork({ path, query, signal, throwOnError: true }),
		};
	})();
	const query = useInfiniteQuery({
		queryKey: reader.infiniteKey,
		queryFn: subjectKnown
			? async ({ pageParam, signal }) => {
					const { data } = await reader.read({ ...request.query, cursor: pageParam }, signal);
					// The review belongs to the reader. It cannot describe another person's activity.
					return userId === undefined
						? data
						: {
								...data,
								content: data.content.map((item) => ({ ...item, outcome: undefined })),
							};
				}
			: skipToken,
		enabled,
		initialPageParam: firstCursor,
		getNextPageParam: (last) => last.nextCursor,
		placeholderData: keepSameSubject({
			workspaceSlug,
			userId,
			team,
			repo,
			kinds,
			operation: reader.infiniteKey[0]._id,
		}),
	});
	useQueryReadRefusal(reader.infiniteKey, query.isError, query.error);
	const syncing = useWorkspaceSyncing(
		workspaceSlug,
		enabled &&
			query.isSuccess &&
			!query.isPlaceholderData &&
			loadedPages(query.data).every((page) => page.content.length === 0),
	);

	const actors = useLatestActors(
		workspaceSlug,
		enabled && subjectKnown && query.isSuccess && !query.isPlaceholderData
			? loadedPages(query.data).flatMap((page) => page.content)
			: [],
	);
	const pausedNextPage = usePausedNextPage(reader.infiniteKey, query.fetchStatus);
	if (!enabled || !subjectKnown) {
		return { status: "loading" };
	}
	return infiniteListState(
		query,
		(pages) => ({
			period: work.period,
			workspaceSlug,
			items: pages.flatMap((page) =>
				page.content.map((item) => ({
					...item,
					latestActor: item.itemId === undefined ? undefined : actors.get(item.itemId),
				})),
			),
			stale: query.isPlaceholderData,
			copy,
			syncing,
		}),
		pausedNextPage,
	);
}
