import { useQuery, useQueryClient } from "@tanstack/react-query";

import { getReviewOptions } from "@/api/@tanstack/react-query.gen";

/** One review of the workspace as it is now, for the page that shows it live. */
export function useCurrentReview(workspaceSlug: string, reviewId: string, enabled: boolean) {
	const client = useQueryClient();
	const options = getReviewOptions({ path: { workspaceSlug, reviewId } });
	return {
		query: useQuery({ ...options, gcTime: 0, staleTime: 0, retry: false, enabled }),
		readAgain: async () => client.invalidateQueries({ queryKey: options.queryKey }),
	};
}
