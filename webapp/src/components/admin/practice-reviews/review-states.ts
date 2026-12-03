import type { UseQueryResult } from "@tanstack/react-query";

import type { ReviewOverview } from "@/api/types.gen";
import { panelState, type PanelState } from "@/components/common/panel-state";

export type ReviewSectionState<T> =
	| PanelState<{ items: T[]; total: number }>
	| { status: "pending" };

/**
 * How many rows a list holds, read without the rows: `stale` while the previous range's count stands
 * in for the range just chosen.
 */
export type ReviewCountState =
	| { status: "loading" }
	| { status: "error"; error: unknown; onRetry: () => void }
	| { status: "ready"; total: number; stale: boolean };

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

/**
 * `pending` is the one state a page of results cannot report for itself: an empty answer from a run
 * still in flight means "not yet", and the identical answer from a finished run means "none". The
 * caller knows which, so it passes `stillRunning` in.
 */
export function toSectionState<T>(
	query: UseQueryResult<{ content: T[]; totalElements: number }, unknown>,
	stillRunning = false,
): ReviewSectionState<T> {
	return panelState(query, ({ content, totalElements }): ReviewSectionState<T> =>
		stillRunning && content.length === 0
			? { status: "pending" }
			: { status: "ready", items: content, total: totalElements },
	);
}
