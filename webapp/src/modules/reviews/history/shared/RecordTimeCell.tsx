import { cn } from "cn";
import { OPEN_ROW_BAR } from "@/components/patterns/results/RecordRow";
import type { StatusDef } from "@/components/patterns/status/status-def";
import { TableCell } from "@/components/ui/table";
import { StatusGlyph, StatusIcon } from "@/domain/learning/StatusTooltip";
import { UTC_DAY_TITLE } from "@/domain/reviews/review-content-state";
import { formatDayTime, formatTime, formatUtcShortDay } from "@/lib/dates";
import { useNow } from "@/lib/hooks/use-now";

interface RecordTimeCellProps {
	/** The record's state as an icon, whose tooltip says the words; absent when it is unknown. */
	status?: StatusDef;
	at: Date;
	/**
	 * `false` draws the state as a plain icon with no focus stop, for a list whose row keeps one
	 * control. The words still reach a screen reader and a pointer's native title.
	 */
	statusTooltip?: boolean;
	/**
	 * Names the day as well, for a table with no day headings: one in an order other than time, where
	 * the same day would otherwise head the rows again each time it came back.
	 */
	withDay?: boolean;
	/** The time names only its UTC day, as a HIDDEN review's times do: the cell says that day. */
	utcDay?: boolean;
}

/** The time of day beside the record's state; the day is the heading above, or `withDay` says it. */
export function RecordTimeCell({
	status,
	at,
	statusTooltip = true,
	withDay = false,
	utcDay = false,
}: RecordTimeCellProps) {
	const today = new Date(useNow());
	return (
		<TableCell className={cn(OPEN_ROW_BAR, "align-top whitespace-nowrap")}>
			<span className="flex min-w-0 items-center gap-2">
				{status !== undefined &&
					(statusTooltip ? <StatusIcon def={status} /> : <StatusGlyph def={status} />)}
				{utcDay ? (
					<time
						dateTime={at.toISOString().slice(0, 10)}
						title={UTC_DAY_TITLE}
						className="font-semibold"
					>
						{formatUtcShortDay(at)}
					</time>
				) : (
					<time dateTime={at.toISOString()} className="font-semibold">
						{withDay ? formatDayTime(at, today) : formatTime(at)}
					</time>
				)}
			</span>
		</TableCell>
	);
}
