import { type QueryKey, useQueryClient } from "@tanstack/react-query";
import { useEffect } from "react";

/**
 * Once `lost`, drops what these reads and their variants hold, and stops the ones that run, so that nothing shows it
 * again. Sends no new read. A failed read keeps its error, which can be the reason for `lost`.
 */
export function useForgetReads(lost: boolean, queryKeys: readonly QueryKey[]) {
	const queryClient = useQueryClient();
	useEffect(() => {
		if (!lost) {
			return;
		}
		for (const query of queryKeys.flatMap((queryKey) =>
			queryClient.getQueryCache().findAll({ queryKey }),
		)) {
			if (query.state.status === "error") {
				if (query.state.data !== undefined) {
					query.setState({ data: undefined, dataUpdatedAt: 0 });
				}
			} else if (query.state.data !== undefined || query.state.fetchStatus !== "idle") {
				query.reset();
			}
		}
	}, [queryClient, lost, queryKeys]);
}
