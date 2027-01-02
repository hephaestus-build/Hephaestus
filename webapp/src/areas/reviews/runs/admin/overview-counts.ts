import { type OutcomeScope, type ReviewListTarget, scopeSearch } from "./review-list-target";
import { FINISHED_REVIEW_STATUSES, finishedCount } from "./review-outcomes";
import type { ReviewCountState, ReviewOverviewState } from "./review-states";

export function finishedInRange(
	overview: ReviewOverviewState,
	scope: OutcomeScope,
): { state: ReviewCountState; list: ReviewListTarget } {
	const list: ReviewListTarget = {
		list: "reviews",
		search: { ...scopeSearch(scope), status: [...FINISHED_REVIEW_STATUSES] },
	};
	if (overview.status !== "ready") {
		return { state: overview, list };
	}
	const { reviews } = overview.overview;
	return {
		state: {
			status: "ready",
			total: finishedCount(reviews),
			stale: overview.stale,
		},
		list,
	};
}
