import type { ReviewOverview } from "@/api/types.gen";
import type { PanelState } from "@/lib/panel-state";

import type { AttentionRange, OutcomeScope } from "./shared/review-list-target";
import type { OverviewRegionState } from "./shared/review-states";

/** The period of the same length before the range, which a total is set against. */
interface PreviousReviewPeriod {
	overview: ReviewOverview;
}

/**
 * The period before, which the totals are set against; failed, they go without a comparison, and
 * `none` where the range has no period before it, all time.
 */
export type PreviousReviewPeriodState =
	| PanelState<{ period: PreviousReviewPeriod }>
	| { status: "none" };

/** What every section of the overview counts from: one range, its figures and the period before. */
export interface OverviewSectionFigures {
	workspaceSlug: string;
	/** The range by name, and the period before it. */
	range: AttentionRange & { previous: string };
	/** The range as the lists' day filters, so every count opens the rows it counts. */
	scope: OutcomeScope;
	overview: OverviewRegionState;
	previous: PreviousReviewPeriodState;
}
