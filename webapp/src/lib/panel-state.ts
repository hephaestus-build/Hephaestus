import type { UseQueryResult } from "@tanstack/react-query";

import { problemKeepsLastRead } from "@/lib/problem-detail";

/**
 * What a region shows while its data is in flight, failed, or in.
 *
 * Not TanStack Query's own `pending | error | success`: a panel's ready state carries data the
 * route composed from several queries, and it treats `data === undefined` as still loading.
 */
export type PanelState<TReady> =
	| { status: "loading" }
	| { status: "error"; error: unknown; onRetry: () => void; pending: boolean }
	| ({ status: "ready" } & TReady);

/**
 * The data a fact may read: none once the query's last read failed. TanStack Query keeps the last
 * successful data through a failed refresh, and a fact built on it would claim what the server no
 * longer confirms.
 */
export function confirmedData<TData>(query: UseQueryResult<TData, unknown>): TData | undefined {
	return query.isError ? undefined : query.data;
}

/** One query's state, with `settled` shaping its data into the ready branch. */
export function panelState<TData, TSettled>(
	query: UseQueryResult<TData, unknown>,
	settled: (data: TData) => TSettled,
): PanelState<never> | TSettled {
	return query.isError || query.isPending ? unsettled(query) : settled(query.data);
}

/** Whether a failed read leaves its last answer standing. The panel must then say that it is not refreshed. */
export function keepsLastRead(query: { isError: boolean; error: unknown; data: unknown }): boolean {
	return query.isError && query.data !== undefined && problemKeepsLastRead(query.error);
}

/**
 * One query's state for a page that stays open while its record changes: a lost connection or a server
 * failure keeps the last answer, and every other failure removes it. The host clears a refused answer
 * from the cache (`useQueryReadRefusal`), so that a later lost connection cannot bring it back.
 */
export function lastReadState<TData, TSettled>(
	query: UseQueryResult<TData, unknown>,
	settled: (data: TData) => TSettled,
): PanelState<never> | TSettled {
	return query.data !== undefined && keepsLastRead(query)
		? settled(query.data)
		: panelState(query, settled);
}

/**
 * A panel's state with nothing in its ready branch: what a hook reports beside data it hands back
 * in every state — empty lists while loading, so a page can draw its skeletons in their shape.
 */
export type LoadState = PanelState<object>;
type PanelFailure = Extract<LoadState, { status: "error" }>;

/** The slice of a TanStack query result the state reads, so a hook hands the result in as it is. */
interface QueryLike {
	isPending: boolean;
	isError: boolean;
	error: unknown;
	fetchStatus?: UseQueryResult["fetchStatus"];
	refetch: (options: { cancelRefetch: boolean }) => unknown;
}

/** One query's state; a failed query retries itself. */
export function queryLoadState(query: QueryLike): LoadState {
	return query.isError || query.isPending ? unsettled(query) : { status: "ready" };
}

/** Whether a read is running, so a failed read's Retry shows as pending and ignores a press. */
export function readInFlight(query: { fetchStatus?: UseQueryResult["fetchStatus"] }): boolean {
	return query.fetchStatus === "fetching" || query.fetchStatus === "paused";
}

/**
 * A failed read that reads again. The query cache keeps a failed read's error while it refetches,
 * so a Retry that covers several reads stays pending until every failed one it started settles.
 */
export function failedReadInFlight(query: {
	isError: boolean;
	fetchStatus?: UseQueryResult["fetchStatus"];
}): boolean {
	return query.isError && readInFlight(query);
}

/** A query that has not settled: failed, with its retry, or still loading. */
function unsettled(query: QueryLike): PanelState<never> {
	return query.isError ? failedReadState(query) : { status: "loading" };
}

/** The action and pending state for a query's failed read. */
export function readRetry(query: Pick<QueryLike, "isError" | "fetchStatus" | "refetch">) {
	const pending = failedReadInFlight(query);
	return {
		pending,
		onRetry: () => {
			if (query.isError && !pending) {
				void query.refetch({ cancelRefetch: false });
			}
		},
	};
}

function failedReadState(query: QueryLike): PanelFailure {
	return { status: "error", error: query.error, ...readRetry(query) };
}

/**
 * Several panels' states as one, for a region that shows them together: failed as soon as one has
 * failed, with one retry for every failure; otherwise loading until every one is in.
 */
export function combinePanelStates(states: readonly LoadState[]): LoadState {
	const failed = states.flatMap((state) => (state.status === "error" ? [state] : []));
	return (
		combineFailures(failed) ??
		(states.some((state) => state.status === "loading")
			? { status: "loading" }
			: { status: "ready" })
	);
}

/** One Retry for the failed reads. Some panels give an access refusal priority over other errors. */
export function combineReadFailures(
	reads: readonly (QueryLike | undefined)[],
	preferError?: (error: unknown) => boolean,
) {
	const failed = reads.filter((read): read is QueryLike => read?.isError === true);
	return combineFailures(failed.map(failedReadState), preferError);
}

function combineFailures(
	failed: readonly PanelFailure[],
	preferError?: (error: unknown) => boolean,
): PanelFailure | undefined {
	const shown = failed.find((state) => preferError?.(state.error) === true) ?? failed[0];
	if (shown === undefined) {
		return;
	}
	const pending = failed.some((state) => state.pending);
	return {
		status: "error",
		error: shown.error,
		pending,
		onRetry: () => {
			if (pending) {
				return;
			}
			for (const state of failed) {
				state.onRetry();
			}
		},
	};
}
