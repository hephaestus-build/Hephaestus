import { millisecondsInWeek } from "date-fns/constants";

import {
	formatUtcDayRange,
	formatUtcMonth,
	formatUtcShortDay,
	formatUtcShortMonth,
	formatUtcWeekday,
} from "@/lib/dates";

/** The instants a view counts between: from inclusive, to exclusive. */
export interface DateSpan {
	from: Date;
	to: Date;
}

/** The length of one bucket of a count over time. */
export type BucketSize = "DAY" | "WEEK" | "MONTH";

/**
 * A count set against the same count in the period before, in words and without a verdict:
 * activity going up or down is neither good nor bad here. "4 more than the previous 30 days".
 */
export function deltaPhrase(current: number, previous: number, period: string): string {
	const difference = current - previous;
	if (difference === 0) {
		return `Same as ${period}`;
	}
	return difference > 0
		? `${difference} more than ${period}`
		: `${-difference} fewer than ${period}`;
}

/**
 * What a page with counts by day says once, near its period. A chart names UTC only on the day
 * that a pointer is on, so that no axis repeats it.
 */
export const UTC_DAYS_NOTE = "Days are in UTC.";

/** Clip the first and last bucket to the measured span. All counts use UTC days. */
export function utcBucketLabel(start: Date, size: BucketSize, span?: DateSpan): string {
	if (size === "DAY") {
		return `${formatUtcWeekday(start)} (UTC)`;
	}
	const end =
		size === "WEEK"
			? start.getTime() + millisecondsInWeek
			: Date.UTC(start.getUTCFullYear(), start.getUTCMonth() + 1);
	const from = Math.max(start.getTime(), span?.from.getTime() ?? -Infinity);
	const to = Math.min(end, span?.to.getTime() ?? Infinity);
	const wholeMonth = size === "MONTH" && from === start.getTime() && to === end;
	const label = wholeMonth
		? formatUtcMonth(start)
		: formatUtcDayRange(new Date(from), new Date(to - 1));
	return `${label} (UTC)`;
}

/** Include the year for earlier dates so two Septembers cannot share a tick. */
export function utcStartLabel(start: Date, size: BucketSize, nowMs: number): string {
	const tick = size === "MONTH" ? formatUtcShortMonth(start) : formatUtcShortDay(start);
	return start.getUTCFullYear() === new Date(nowMs).getUTCFullYear()
		? tick
		: `${tick} ${start.getUTCFullYear()}`;
}
