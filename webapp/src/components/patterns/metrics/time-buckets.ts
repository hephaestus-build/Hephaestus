import { millisecondsInDay, millisecondsInWeek } from "date-fns/constants";

import type { TimeBucketSize } from "@/api/types.gen";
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

/** Clip the first and last bucket to the measured span. All counts use UTC days. */
export function utcBucketLabel(start: Date, size: TimeBucketSize, span?: DateSpan): string {
	if (size === "DAY") {
		return `${formatUtcWeekday(start)} (UTC)`;
	}
	const { from, to } = utcBucketWindow(start, size, span);
	const wholeMonth =
		size === "MONTH" &&
		from.getTime() === start.getTime() &&
		to.getTime() === Date.UTC(start.getUTCFullYear(), start.getUTCMonth() + 1);
	const label = wholeMonth
		? formatUtcMonth(start)
		: formatUtcDayRange(from, new Date(to.getTime() - 1));
	return `${label} (UTC)`;
}

export function utcBucketWindow(start: Date, size: TimeBucketSize, span?: DateSpan): DateSpan {
	const end =
		size === "MONTH"
			? Date.UTC(start.getUTCFullYear(), start.getUTCMonth() + 1)
			: start.getTime() + (size === "WEEK" ? millisecondsInWeek : millisecondsInDay);
	return {
		from: new Date(Math.max(start.getTime(), span?.from.getTime() ?? -Infinity)),
		to: new Date(Math.min(end, span?.to.getTime() ?? Infinity)),
	};
}

/** Include the year for earlier dates so two Septembers cannot share a tick. */
export function utcStartLabel(start: Date, size: TimeBucketSize, nowMs: number): string {
	const tick = size === "MONTH" ? formatUtcShortMonth(start) : formatUtcShortDay(start);
	return start.getUTCFullYear() === new Date(nowMs).getUTCFullYear()
		? tick
		: `${tick} ${start.getUTCFullYear()}`;
}
