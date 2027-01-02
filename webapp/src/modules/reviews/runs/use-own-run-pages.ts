import { useQueries } from "@tanstack/react-query";

import { getRunPageOptions } from "@/api/@tanstack/react-query.gen";

/** What the reader may open of each run of a review of their own work. */
export function useOwnRunPages(workspaceSlug: string, runs: readonly string[], enabled: boolean) {
	return useQueries({
		queries: runs.map((run) => ({
			...getRunPageOptions({ path: { workspaceSlug, run } }),
			enabled,
			gcTime: 0,
			retry: false,
		})),
	});
}
