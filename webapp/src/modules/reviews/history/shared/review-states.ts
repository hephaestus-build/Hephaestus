import type { ReviewOverview } from "@/api/types.gen";
import type { PanelState } from "@/lib/panel-state";
import type { ShownSum } from "@/lib/small-counts";

/**
 * How many rows a list holds, read without the rows: `stale` while the previous range's count stands
 * in for the range just chosen. `null` or a missing part where the server withholds the figure.
 */
export type ReviewCountState = PanelState<{ total: ShownSum | null; stale: boolean }>;

/**
 * The overview once it is in: current, or stale — the previous range's, standing in while the range
 * just chosen loads.
 */
export type ReviewOverviewState = PanelState<{
	overview: ReviewOverview;
	stale: boolean;
}>;

/** The overview as a region under the page draws it: the page reports a failure once, for all of them. */
export type OverviewRegionState = Exclude<ReviewOverviewState, { status: "error" }>;

/** Keep refreshing while reviews in the range are queued or running. */
export function reviewsActive({ reviews }: ReviewOverview): boolean {
	return reviews.queued !== 0 || reviews.running !== 0;
}
