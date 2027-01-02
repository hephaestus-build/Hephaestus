import type { PanelState } from "@/lib/panel-state";
import type { ShownSum } from "@/lib/small-counts";
import type { ReviewListTarget } from "@/modules/reviews/history/list-target";
import { FINISHED_REVIEW_STATUSES, finishedCount } from "@/modules/reviews/history/review-outcomes";
import {
	type OutcomeScope,
	scopeSearch,
} from "@/modules/reviews/history/shared/review-list-target";
import type { ReviewOverviewState } from "@/modules/reviews/history/shared/review-states";

/**
 * How many rows a list holds, read without the rows: `stale` while the previous range's count stands
 * in for the range just chosen. `null` or a missing part where the server withholds the figure.
 */
export type ReviewCountState = PanelState<{ total: ShownSum | null; stale: boolean }>;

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
