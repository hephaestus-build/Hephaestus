import { useQuery } from "@tanstack/react-query";

import { getReviewTabCountsOptions } from "@/api/@tanstack/react-query.gen";
import type { ReviewScope } from "@/areas/reviews/admin/practice-reviews/review-scope";
import { reviewTabCountsQuery } from "@/areas/reviews/admin/practice-reviews/review-search";
import { problemIsRetryable } from "@/lib/problem-detail";
import { retryQuery } from "@/runtime/tanstack-query/query-defaults";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** Count reads refresh once a minute while the page is visible. */
const COUNT_REFRESH_MS = 60_000;

/** `enabled` is false on a page that shows no tabs, so it reads and polls nothing. */
export function useReviewTabCounts(workspaceSlug: string, search: ReviewScope, enabled = true) {
	const options = getReviewTabCountsOptions({
		path: { workspaceSlug },
		query: reviewTabCountsQuery(search),
	});
	const counts = useQuery({
		...options,
		enabled,
		retry: retryQuery,
		refetchInterval: COUNT_REFRESH_MS,
	});
	useQueryReadRefusal(options.queryKey, counts.isError, counts.error);
	const data = counts.isError && !problemIsRetryable(counts.error) ? undefined : counts.data;
	return {
		reviews: data?.reviews,
		checks: data?.checks,
		problems: data?.problems,
		feedback: data?.feedback,
	};
}
