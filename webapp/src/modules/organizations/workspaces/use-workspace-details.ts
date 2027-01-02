import { useQuery, useQueryClient } from "@tanstack/react-query";

import {
	workspaceDetailsOptions,
	workspaceListOptions,
} from "@/modules/organizations/workspaces/workspace-cache";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** Reads the workspace again, here and in the list, after a change of another module reached it. */
export function useRefreshWorkspace(workspaceSlug: string) {
	const queryClient = useQueryClient();
	return async () => {
		await Promise.all([
			queryClient.invalidateQueries({ queryKey: workspaceDetailsOptions(workspaceSlug).queryKey }),
			queryClient.invalidateQueries({ queryKey: workspaceListOptions().queryKey }),
		]);
	};
}

export function useWorkspaceDetails(workspaceSlug: string) {
	const options = workspaceDetailsOptions(workspaceSlug);
	const query = useQuery(options);
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	return { query, refresh: useRefreshWorkspace(workspaceSlug) };
}
