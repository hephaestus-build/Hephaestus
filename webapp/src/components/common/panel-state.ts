import type { UseQueryResult } from "@tanstack/react-query";

/**
 * What a region shows while its data is in flight, failed, or in.
 *
 * Not TanStack Query's own `pending | error | success`: a panel's ready state carries data the
 * route composed from several queries, and it treats `data === undefined` as still loading.
 */
export type PanelState<TReady> =
	| { status: "loading" }
	| { status: "error"; error: unknown; onRetry: () => void; pending?: boolean }
	| ({ status: "ready" } & TReady);

/** One query's state, with `settled` shaping its data into the ready branch. */
export function panelState<TData, TSettled>(
	query: UseQueryResult<TData, unknown>,
	settled: (data: TData) => TSettled,
): PanelState<never> | TSettled {
	return query.isError || query.isPending ? unsettled(query) : settled(query.data);
}

/**
 * A panel's state with nothing in its ready branch: what a hook reports beside data it hands back
 * in every state — empty lists while loading, so a page can draw its skeletons in their shape.
 */
export type LoadState = PanelState<object>;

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
	if (!query.isError) {
		return { status: "loading" };
	}
	const pending = readInFlight(query);
	return {
		status: "error",
		error: query.error,
		pending: pending || undefined,
		onRetry: () => {
			if (!pending) {
				void query.refetch({ cancelRefetch: false });
			}
		},
	};
}

/**
 * Several panels' states as one, for a region that shows them together: failed as soon as one has
 * failed, with one retry for every failure; otherwise loading until every one is in.
 */
export function combinePanelStates(states: readonly LoadState[]): LoadState {
	const failed = states.flatMap((state) => (state.status === "error" ? [state] : []));
	const [first] = failed;
	if (first) {
		const pending = failed.some((state) => state.pending === true);
		return {
			status: "error",
			error: first.error,
			pending: pending || undefined,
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
	return states.some((state) => state.status === "loading")
		? { status: "loading" }
		: { status: "ready" };
}

/**
 * The state as the three props a region that renders through every branch takes — a page whose
 * header and tabs stand while the body loads — so the route derives them once.
 */
export function loadProps(state: LoadState): {
	isLoading: boolean;
	error?: unknown;
	onRetry?: () => void;
} {
	return state.status === "error"
		? { isLoading: false, error: state.error, onRetry: state.onRetry }
		: { isLoading: state.status === "loading" };
}
