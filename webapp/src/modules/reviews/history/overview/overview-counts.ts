import { FINISHED_REVIEW_STATUSES, finishedCount } from "@/modules/reviews/history/review-outcomes";
import {
	type OutcomeScope,
	type ReviewListTarget,
	scopeSearch,
} from "@/modules/reviews/history/shared/review-list-target";
import type {
	ReviewCountState,
	ReviewOverviewState,
} from "@/modules/reviews/history/shared/review-states";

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
