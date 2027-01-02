import { useMutation, useQueryClient } from "@tanstack/react-query";

import { resolveWorkLinkOptions } from "@/api/@tanstack/react-query.gen";

/** Finds the work that a link to a tool names, when the reader opens the link. */
export function useWorkLinkTarget(workspaceSlug: string, url: string) {
	const client = useQueryClient();
	return useMutation({
		mutationFn: async () =>
			client.query({
				...resolveWorkLinkOptions({ path: { workspaceSlug }, query: { url } }),
				gcTime: 0,
				staleTime: 0,
				retry: false,
			}),
	});
}
