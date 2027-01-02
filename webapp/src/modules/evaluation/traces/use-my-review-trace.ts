import { useQuery, useQueryClient } from "@tanstack/react-query";

import { getMyEvaluationTraceOptions } from "@/api/@tanstack/react-query.gen";

/** One review of the reader's own work with its runs and results, for the page that shows it live. */
export function useMyReviewTrace(workspaceSlug: string, reviewId: string, enabled: boolean) {
	const client = useQueryClient();
	const options = getMyEvaluationTraceOptions({ path: { workspaceSlug, reviewId } });
	return {
		query: useQuery({ ...options, gcTime: 0, staleTime: 0, retry: false, enabled }),
		readAgain: async () => client.invalidateQueries({ queryKey: options.queryKey }),
	};
}
