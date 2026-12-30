import { type DateSpan, utcBucketLabel } from "@/components/patterns/metrics/time-buckets";
import type { PanelState } from "@/lib/panel-state";

import type { WorkNoun } from "@/api/types.gen";
import { count } from "@/integrations/items/phrasing";
import { formatNumber } from "@/lib/numbers";
import type { ActivityOverview, ActivityTally, ActivityWeek } from "./activity-tally";

/** The period before the range, of the same length, that a figure is set against. */
export interface PreviousPeriod {
	tally: ActivityTally;
	/** "the previous 30 days": the period after "than" or "as". */
	name: string;
}

/**
 * An overview once it is in: current, with the span it was read for and — once it is in too — the
 * period before it; or stale — the previous range's, standing in while the range just chosen loads,
 * for a span nobody should label it with and set against nothing.
 */
export type ActivityOverviewState = PanelState<
	{ overview: ActivityOverview } & (
		| { stale: false; span: DateSpan; previous?: PreviousPeriod }
		| { stale: true }
	)
>;

/** A small positive average must stay distinct from an empty period. */
export function averagePerBucket(total: number, buckets: number): string {
	const average = buckets === 0 ? 0 : total / buckets;
	return average > 0 && average < 0.1 ? "<0.1" : average.toFixed(1);
}

/** The span an overview's bucket labels may be clipped to: none while it is stale. */
export function readSpan(
	state: { stale: false; span: DateSpan } | { stale: true },
): DateSpan | undefined {
	return state.stale ? undefined : state.span;
}

/** The week with the highest count, the earliest on a tie; none when nothing happened. */
export function busiestWeek(
	weeks: readonly { start: Date; count: number }[],
): { week: { start: Date; count: number }; count: number } | undefined {
	let busiest: { week: { start: Date; count: number }; count: number } | undefined;
	for (const week of weeks) {
		if (week.count > 0 && (busiest === undefined || week.count > busiest.count)) {
			busiest = { week, count: week.count };
		}
	}
	return busiest;
}

/**
 * A chart's words for a reader who does not see it, in actual values and no adjectives: "3 code
 * changes merged. Busiest week 21–27 September 2026, 2".
 */
export function weeksSummary(
	overview: Pick<ActivityOverview, "tally" | "weeks">,
	span: DateSpan | undefined,
	total: (tally: ActivityTally) => number,
	unit: WorkNoun,
): string {
	return countedWeeksSummary(
		total(overview.tally),
		overview.weeks.map((week) => ({ start: week.start, count: total(week.tally) })),
		span,
		unit,
	);
}

/** The accessible summary from any source's actual headline and weekly counts. */
export function countedWeeksSummary(
	total: number,
	weeks: readonly { start: Date; count: number }[],
	span: DateSpan | undefined,
	unit: WorkNoun,
): string {
	const headline = count(total, unit);
	const busiest = busiestWeek(weeks);
	if (busiest === undefined) {
		return headline;
	}
	return `${headline}. Busiest week ${utcBucketLabel(busiest.week.start, "WEEK", span)}, ${formatNumber(busiest.count)}`;
}

/** One chart row per week: its start, and its count. */
export function weekRows(
	weeks: readonly ActivityWeek[],
	total: (tally: ActivityTally) => number,
): { start: number; count: number }[] {
	return weeks.map(({ start, tally }) => ({ start: start.getTime(), count: total(tally) }));
}
