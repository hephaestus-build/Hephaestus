import { useNow } from "@/components/common/use-now";
import { UTC_DAY_TITLE } from "@/components/practice-vocabulary/review-content-state";
import { formatCalendarDate, formatDayTime } from "@/lib/dates";

export interface ReviewDayTimeProps {
	/** Absent when the record has no such time, which reads as a dash rather than as "now". */
	at: Date | undefined;
	/** The time names only its UTC day, as a HIDDEN review's times do: the date, with no clock time. */
	utcDay?: boolean;
	className?: string;
}

/**
 * When something happened, as a day and a time in plain text: "6 Oct, 14:05". It is no tooltip
 * button, so a row or a level keeps its focus stops for what the reader acts on, and the time can
 * be read and compared against a log without a hover.
 */
export function ReviewDayTime({ at, utcDay = false, className }: ReviewDayTimeProps) {
	const today = new Date(useNow());
	if (at === undefined) {
		return <span className={className}>–</span>;
	}
	if (utcDay) {
		return (
			<time dateTime={at.toISOString().slice(0, 10)} title={UTC_DAY_TITLE} className={className}>
				{formatCalendarDate(at)}
			</time>
		);
	}
	return (
		<time dateTime={at.toISOString()} className={className}>
			{formatDayTime(at, today)}
		</time>
	);
}
