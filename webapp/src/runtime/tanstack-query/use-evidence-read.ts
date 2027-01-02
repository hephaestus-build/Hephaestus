import { type QueryKey, useQueries, useQuery, type UseQueryOptions } from "@tanstack/react-query";

import { type PanelState, panelState } from "@/lib/panel-state";

import { useQueriesReadRefusal, useQueryReadRefusal } from "./use-query-read-refusal";

/**
 * The read of an answer that can hold a quote from a person's work. The server checks the reader's
 * access on each read, so a page shows such an answer only from a read that it made itself:
 *
 * - Each mount reads, also when the cache holds an answer that looks fresh. Until that read
 *   succeeds, the state is `loading`.
 * - The cache keeps nothing after the last reader of the answer has left.
 * - A failed read shows no earlier answer, and a refusal also takes it out of the cache.
 * - Nothing reads again in the background. To read again, mount the part again with a `key`, such
 *   as the state of a run that completes, or invalidate the query after a write.
 */
const POLICY = {
	gcTime: 0,
	staleTime: 0,
	refetchOnMount: "always",
	refetchOnWindowFocus: false,
	refetchOnReconnect: false,
	retry: false,
} as const;

export function useEvidenceRead<
	TQueryFnData,
	TError,
	TData = TQueryFnData,
	TQueryKey extends QueryKey = QueryKey,
>(options: UseQueryOptions<TQueryFnData, TError, TData, TQueryKey>) {
	const read = useQuery({ ...options, ...POLICY });
	useQueryReadRefusal(options.queryKey, read.isError, read.error);
	// Another mounted reader can keep the same query alive. Wait for this mount's own access check.
	return panelState(read, (data): PanelState<{ data: TData }> =>
		read.isFetchedAfterMount ? { status: "ready", data } : { status: "loading" },
	);
}

/**
 * The same for a list of reads whose length the page does not know before it renders. Each place
 * holds its answer, or nothing while its read runs and after it failed.
 */
export function useEvidenceReads<
	TQueryFnData,
	TError,
	TData = TQueryFnData,
	TQueryKey extends QueryKey = QueryKey,
>(options: readonly UseQueryOptions<TQueryFnData, TError, TData, TQueryKey>[]) {
	const reads = useQueries({ queries: options.map((each) => ({ ...each, ...POLICY })) });
	useQueriesReadRefusal(
		options.map(({ queryKey }) => queryKey),
		reads,
	);
	return reads.map((read) => (read.isSuccess && read.isFetchedAfterMount ? read.data : undefined));
}
