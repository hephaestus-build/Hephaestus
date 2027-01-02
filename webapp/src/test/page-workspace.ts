import { useQuery } from "@tanstack/react-query";

import { client } from "@/api/client.gen";
import type { Workspace } from "@/api/types.gen";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const PAGE_WORKSPACE_KEY = ["page workspace"];

/** The workspace that a page hands to a hook of another module, read from the server of the test. */
export function usePageWorkspace(workspaceSlug: string) {
	const query = useQuery<Workspace, unknown>({
		queryKey: PAGE_WORKSPACE_KEY,
		queryFn: async () => {
			const { data } = await client.get<{ 200: Workspace }, unknown, true>({
				url: `/workspaces/${workspaceSlug}`,
				throwOnError: true,
			});
			return data;
		},
	});
	useQueryReadRefusal(PAGE_WORKSPACE_KEY, query.isError, query.error);
	return query;
}
