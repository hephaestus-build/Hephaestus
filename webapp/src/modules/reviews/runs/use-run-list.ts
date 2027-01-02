import { useQuery } from "@tanstack/react-query";

import { listRunsOptions } from "@/api/@tanstack/react-query.gen";

/** One page of the latest runs of a workspace. */
export function useRunList(workspaceSlug: string, page: number) {
	return useQuery({
		...listRunsOptions({ path: { workspaceSlug }, query: { page, size: 25 } }),
		gcTime: 0,
		refetchInterval: 15_000,
	});
}
