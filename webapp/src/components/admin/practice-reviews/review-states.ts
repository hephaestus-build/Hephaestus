import type { ReviewOverview } from "@/api/types.gen";
import type { PanelState } from "@/components/common/panel-state";
import type { ShownSum } from "@/lib/small-counts";

/**
 * How many rows a list holds, read without the rows: `stale` while the previous range's count stands
 * in for the range just chosen. `null` or a missing part where the server withholds the figure.
 */
export type ReviewCountState = PanelState<{ total: ShownSum | null; stale: boolean }>;

/** The period of the same length before the range, which a total is set against. */
interface PreviousReviewPeriod {
	overview: ReviewOverview;
}

/**
 * The overview once it is in: current, or stale — the previous range's, standing in while the range
 * just chosen loads.
 */
export type ReviewOverviewState = PanelState<{
	overview: ReviewOverview;
	stale: boolean;
}>;

/**
 * The period before, which the totals are set against; failed, they go without a comparison, and
 * `none` where the range has no period before it, all time.
 */
export type PreviousReviewPeriodState =
	| PanelState<{ period: PreviousReviewPeriod }>
	| { status: "none" };

/** The overview as a region under the page draws it: the page reports a failure once, for all of them. */
export type OverviewRegionState = Exclude<ReviewOverviewState, { status: "error" }>;
