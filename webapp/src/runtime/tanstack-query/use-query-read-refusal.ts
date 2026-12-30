import { useQueryClient, type QueryClient, type QueryKey } from "@tanstack/react-query";
import { useEffect } from "react";

import { problemIsRetryable } from "@/lib/problem-detail";

/** Also used by a route preload, when no observer is mounted to clear refused data. */
export function clearRefusedRead(queryClient: QueryClient, queryKey: QueryKey, error: unknown) {
	if (problemIsRetryable(error)) {
		return;
	}
	// Different readers can share a generated key and use distinct query hashes.
	for (const cached of queryClient.getQueryCache().findAll({ queryKey, exact: true })) {
		if (cached.state.error === error && cached.state.data !== undefined) {
			cached.setState({ data: undefined, dataUpdatedAt: 0 });
		}
	}
}
/** Active resetQueries refetches. Clear refused data without issuing another read or losing the error. */
export function useQueryReadRefusal(queryKey: QueryKey, isError: boolean, error: unknown) {
	const queryClient = useQueryClient();
	useEffect(() => {
		if (isError) {
			clearRefusedRead(queryClient, queryKey, error);
		}
	}, [queryClient, queryKey, isError, error]);
}
