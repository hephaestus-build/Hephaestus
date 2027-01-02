import { skipToken, useQuery } from "@tanstack/react-query";

import { listReviewsOptions } from "@/api/@tanstack/react-query.gen";
import { isActiveReview } from "@/domain/reviews/review-status-defs";
import { ACTIVE_POLL_MS } from "@/runtime/tanstack-query/query-defaults";

/** How many reviews the sheet of a piece of work lists; the Reviews tab has all of them. */
const WORK_REVIEWS = 20;

/** The newest reviews of one piece of work. `running` keeps the read current while a review runs. */
export function useWorkReviews(workspaceSlug: string, itemId: string, running: boolean) {
	return useQuery({
		...listReviewsOptions({ path: { workspaceSlug }, query: { itemId, size: WORK_REVIEWS } }),
		// The two reads poll on their own, so the end of a review can reach the trace first.
		refetchInterval: ({ state }) =>
			running || state.data?.content.some(({ status }) => isActiveReview(status)) === true
				? ACTIVE_POLL_MS
				: false,
	});
}

/** Whether a review of this work waits or runs. Without an id there is nothing to ask. */
export function useWorkHasActiveReview(workspaceSlug: string, itemId: string | undefined): boolean {
	const options = listReviewsOptions({
		path: { workspaceSlug },
		query: { itemId, status: ["QUEUED", "RUNNING"], size: 1 },
	});
	const query = useQuery({
		...options,
		queryFn: itemId === undefined ? skipToken : options.queryFn,
		// Another review of the work ends with no signal to this sheet, so ask again while one is active.
		refetchInterval: ({ state }) =>
			(state.data?.content.length ?? 0) > 0 ? ACTIVE_POLL_MS : false,
	});
	return (query.data?.content.length ?? 0) > 0;
}
