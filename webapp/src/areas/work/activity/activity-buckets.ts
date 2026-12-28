import { millisecondsInWeek } from "date-fns/constants";
import { type DateSpan, utcBucketLabel } from "@/components/patterns/metrics/time-buckets";
import type { PanelState } from "@/lib/panel-state";

import type { Noun } from "./activity-kind-defs";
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

/** How often, on average, per bucket of the range: one decimal, "0.6". */
export function averagePerBucket(total: number, buckets: number): string {
	return (buckets === 0 ? 0 : total / buckets).toFixed(1);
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
 * A chart's words for a reader who does not see it, in actual values and no adjectives: "3 pull
 * requests merged. Busiest week 21–27 September 2026, 2".
 */
export function weeksSummary(
	overview: Pick<ActivityOverview, "tally" | "weeks">,
	span: DateSpan | undefined,
	count: (tally: ActivityTally) => number,
	unit: Noun,
): string {
	return countedWeeksSummary(
		count(overview.tally),
		overview.weeks.map((week) => ({ start: week.start, count: count(week.tally) })),
		span,
		unit,
	);
}

/** The accessible summary from any source's actual headline and weekly counts. */
export function countedWeeksSummary(
	total: number,
	weeks: readonly { start: Date; count: number }[],
	span: DateSpan | undefined,
	unit: Noun,
): string {
	const headline = `${total} ${total === 1 ? unit.one : unit.many}`;
	const busiest = busiestWeek(weeks);
	if (busiest === undefined) {
		return headline;
	}
	return `${headline}. Busiest week ${utcBucketLabel(busiest.week.start, "WEEK", span)}, ${busiest.count}`;
}

/** One chart row per week: its start, and its count. */
export function weekRows(
	weeks: readonly ActivityWeek[],
	count: (tally: ActivityTally) => number,
): { start: number; count: number }[] {
	return weeks.map(({ start, tally }) => ({ start: start.getTime(), count: count(tally) }));
}
/** A selected UTC week is clipped to the same bounds as the figures above it. */
export function selectedActivityWeek(state: ActivityOverviewState, day?: string) {
	if (day === undefined || state.status !== "ready" || state.stale) {
		return;
	}
	const start = state.overview.weeks.find(
		(week) => week.start.toISOString().slice(0, 10) === day,
	)?.start;
	if (start === undefined) {
		return;
	}
	return {
		start,
		span: {
			from: new Date(Math.max(start.getTime(), state.span.from.getTime())),
			to: new Date(Math.min(start.getTime() + millisecondsInWeek, state.span.to.getTime())),
		},
	};
}
