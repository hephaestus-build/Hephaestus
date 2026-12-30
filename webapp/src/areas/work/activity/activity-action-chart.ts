import { millisecondsInDay } from "date-fns/constants";
import type { ActivityAction, ActivityPeople } from "@/api/types.gen";
import type { DateSpan } from "@/components/patterns/metrics/time-buckets";
import { ACTIVITY_CATEGORY_DEFS } from "./activity-kind-defs";
import type { ActivityCategory } from "./activity-search";
import { weekStarts } from "./activity-tally";

export type ActionSeries = ActivityPeople["actionSeries"];
export type Interval = "DAY" | "WEEK";

export function dayStarts({ from, to }: DateSpan) {
	const starts: Date[] = [];
	if (from >= to) {
		return starts;
	}
	for (
		let start = new Date(from).setUTCHours(0, 0, 0, 0);
		start < to.getTime();
		start += millisecondsInDay
	) {
		starts.push(new Date(start));
	}
	return starts;
}

// Opened, merged and closed can all describe the same item. Only decisions and comments
// have additive headlines. A review here counts once per decision, including dismissed reviews.
export function actionTotal(category: ActivityCategory, actions: readonly ActivityAction[]) {
	let total = 0;
	for (const { kind, count } of actions) {
		if (category === "pull-requests" && kind !== "PULL_REQUEST_MERGED") {
			continue;
		}
		if (category === "issues" && kind !== "ISSUE_OPENED") {
			continue;
		}
		total += count;
	}
	return total;
}

export function actionChart(
	series: ActionSeries,
	category: ActivityCategory,
	interval: Interval,
	span: DateSpan,
) {
	const daily = interval === "DAY";
	const starts = daily ? dayStarts(span) : weekStarts(span.from, span.to);
	const byStart = new Map(
		(daily ? series.days : series.weeks).map(({ start, actions }) => [start.getTime(), actions]),
	);
	const keys = ACTIVITY_CATEGORY_DEFS[category].kinds;
	const buckets = starts.map((start) => {
		const actions = byStart.get(start.getTime());
		const kinds = keys.map((kind) => ({
			kind,
			count: actions?.find((action) => action.kind === kind)?.count ?? 0,
		}));
		return { start, kinds, count: actionTotal(category, kinds) };
	});
	const kinds = keys.map((kind) => {
		let count = 0;
		for (const bucket of buckets) {
			count += bucket.kinds.find((action) => action.kind === kind)?.count ?? 0;
		}
		return { kind, count };
	});
	return { category, buckets, kinds, total: actionTotal(category, kinds) };
}
