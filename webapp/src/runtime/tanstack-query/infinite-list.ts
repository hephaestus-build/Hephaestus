import { type InfiniteData, type QueryKey, useQueryClient } from "@tanstack/react-query";

import { isRecord } from "@/lib/is-record";
import { type LoadState, type PanelState, queryLoadState } from "@/lib/panel-state";
import { problemIsRetryable } from "@/lib/problem-detail";

import { loadedPages, type OffsetPage } from "./list-pages";

/** A loaded list could not refresh; its retained rows may be out of date. */
export interface RefreshFailure {
	error: unknown;
	onRetry: () => void;
	pending: boolean;
}

/** An infinite list's paging, once its first page is in. */
export interface MorePages {
	refreshFailure?: RefreshFailure;
	hasMore: boolean;
	isLoadingMore: boolean;
	/**
	 * Whether the loaded pages are being read again, as a poll does. A request for the next page
	 * made meanwhile is dropped, so the end of the list waits for this to finish.
	 */
	isRefreshing?: boolean;
	/** The rows belong to the filters before the last change. The list for the new ones is on its way. */
	isStale?: boolean;
	/**
	 * Why the last request for another page failed. The error stays during Retry, along with
	 * the pages already loaded.
	 */
	loadMoreError?: unknown;
	onLoadMore: () => void;
}

/** The slice of an infinite query the state reads, so a hook hands its result in as it is. */
export interface InfiniteQueryLike<TPage> {
	isPending: boolean;
	isError: boolean;
	isFetchNextPageError: boolean;
	isRefetchError: boolean;
	isFetching: boolean;
	isPlaceholderData?: boolean;
	fetchStatus?: "idle" | "fetching" | "paused";
	error: unknown;
	data: InfiniteData<TPage> | undefined;
	hasNextPage: boolean;
	isFetchingNextPage: boolean;
	refetch: () => unknown;
	fetchNextPage: (options: { cancelRefetch: boolean }) => unknown;
}

const READY: LoadState = { status: "ready" };

/** Only the cache knows the direction of a paused read before the first error settles. */
export function usePausedNextPage(
	queryKey: QueryKey,
	fetchStatus: InfiniteQueryLike<unknown>["fetchStatus"],
) {
	const queryClient = useQueryClient();
	return (
		fetchStatus === "paused" &&
		queryClient
			.getQueryCache()
			.findAll({ queryKey, exact: true })
			.some(({ state }) => state.fetchMeta?.fetchMore?.direction === "forward")
	);
}

/** What decides whether the rows of one list can stand in for another: whose they are and how they are ordered. */
function listOf(queryKey: QueryKey) {
	const [part] = queryKey;
	const path = isRecord(part) && isRecord(part.path) ? part.path : {};
	const query = isRecord(part) && isRecord(part.query) ? part.query : {};
	return { workspaceSlug: path.workspaceSlug, sort: query.sort };
}

/**
 * The earlier rows of a paged list, for `placeholderData`: they stay, and `isStale` marks them, while
 * the list reads for new filters, so the row that gave a command keeps the focus. Three cases show
 * the skeleton instead:
 *
 * - Another workspace or another order. The page lays rows out by the order that the address names.
 * - An earlier list without rows. Its empty state would speak about filters that nobody has read.
 * - A read of these filters that failed. Rows that the server refused must not come back.
 */
export function useEarlierRows(queryKey: QueryKey) {
	const queryClient = useQueryClient();
	return <TData>(
		previous: TData | undefined,
		previousQuery: { queryKey: QueryKey } | undefined,
	) => {
		if (previousQuery === undefined || !hasRows(previous)) {
			return;
		}
		const now = listOf(queryKey);
		const earlier = listOf(previousQuery.queryKey);
		const failed = queryClient
			.getQueryCache()
			.findAll({ queryKey, exact: true })
			.some(({ state }) => state.errorUpdatedAt > 0);
		return !failed && earlier.workspaceSlug === now.workspaceSlug && earlier.sort === now.sort
			? previous
			: undefined;
	};
}

function hasRows(data: unknown) {
	return (
		isRecord(data) &&
		Array.isArray(data.pages) &&
		data.pages.some(
			(page) => isRecord(page) && Array.isArray(page.content) && page.content.length > 0,
		)
	);
}

/**
 * One infinite query as a panel's state: loading or failed until its first page is in, then the
 * loaded pages shaped by `settled`. Retryable next-page and refresh failures keep those pages and
 * expose their errors separately. A refused read fails the panel; its host clears refused cache
 * data so a later transport error cannot restore it.
 */
export function infiniteListState<TPage, TReady extends object>(
	query: InfiniteQueryLike<TPage>,
	settled: (pages: TPage[]) => TReady,
	pausedNextPage: boolean,
): PanelState<TReady & MorePages> {
	const retained =
		query.data !== undefined &&
		(query.isFetchNextPageError || query.isRefetchError) &&
		problemIsRetryable(query.error);
	if (query.data === undefined && !query.isError) {
		return { status: "loading" };
	}
	const state = retained ? READY : queryLoadState(query);
	if (state.status !== "ready") {
		return state;
	}
	const more: MorePages = {
		hasMore: query.hasNextPage,
		isLoadingMore: query.isFetchingNextPage || pausedNextPage,
		isRefreshing: query.isFetching && !query.isFetchingNextPage,
		isStale: query.isPlaceholderData === true,
		// A press while the list is already fetching — a poll's refetch, or the last press — does
		// nothing, rather than cancel that read.
		onLoadMore: () => {
			void query.fetchNextPage({ cancelRefetch: false });
		},
	};
	if (query.isRefetchError) {
		more.refreshFailure = {
			error: query.error,
			pending: query.isFetching,
			onRetry: () => {
				void query.refetch();
			},
		};
	}
	if (query.isFetchNextPageError) {
		more.loadMoreError = query.error;
	}
	return { status: "ready", ...settled(loadedPages(query.data)), ...more };
}

/** A paged list's state: its loaded rows as one list, and the total the server counted. */
export type PagedListState<TRow> = PanelState<{ rows: TRow[]; total?: number } & MorePages>;

/**
 * One infinite query over numbered pages as a list's state. The pages are offsets, so a row added
 * above a loaded page pushes that page's last row onto the next page. `keyOf` names a row, and a row
 * that two pages hold stays in its first place with its newest data.
 */
export function pagedListState<TRow>(
	query: InfiniteQueryLike<OffsetPage<TRow>>,
	keyOf: (row: TRow) => string,
	pausedNextPage: boolean,
): PagedListState<TRow> {
	return infiniteListState(
		query,
		(pages) => ({
			rows: [
				...new Map(pages.flatMap((page) => page.content).map((row) => [keyOf(row), row])).values(),
			],
			total: pages[0]?.totalElements,
		}),
		pausedNextPage,
	);
}
