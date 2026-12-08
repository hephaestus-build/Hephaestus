import type { ReactNode } from "react";

import { cn } from "cn";
import { Skeleton } from "@/components/ui/skeleton";
import {
	TimelineConnector,
	TimelineItem as TimelineEvent,
	TimelineMarker,
	TimelineTime,
} from "@/components/ui/timeline";

/** The row: label column, rail, content; below `sm` the label sits over the content. */
const ROW =
	"group grid min-w-0 grid-cols-[1rem_minmax(0,1fr)] gap-x-3 sm:grid-cols-[4.5rem_1rem_minmax(0,1fr)]";
/**
 * From `sm` up the label stands in a box as high as the card's head (62 px) with its lines centered
 * in it, so its middle is the dot's whatever it holds: one line ("2 days ago") or the day over the
 * time.
 */
const LABEL =
	"col-start-2 mb-1 flex w-fit gap-1 sm:col-start-1 sm:row-start-1 sm:h-[62px] sm:flex-col sm:items-end sm:justify-center";
const RAIL = "relative col-start-1 row-start-1 row-end-3 sm:col-start-2";
/**
 * The dot's box, one text line high (h-5), centered by flex on the middle of the card's head: the
 * white box with the observation's words and its work, 60 px high for one observation and about as
 * high for a review's own head, so its middle sits 31 px below the card's top. The label beside it
 * shares that middle (`LABEL`). Below `sm` the label stands over the card, and
 * the dot keeps to the label's first line.
 */
const DOT_BOX = "absolute inset-x-0 top-0 z-10 flex h-5 items-center justify-center sm:top-[21px]";
/**
 * The rail starts at the dot's middle, so dot and line share one axis. The line below the last
 * row hides by position, not by UI SDK's `data-last`: placeholder rows follow the last event while
 * the next page loads, and the rail must run on into them.
 */
const LINE = "absolute top-2.5 bottom-0 left-1/2 -translate-x-1/2 sm:top-[31px]";
/**
 * The rail's piece above the dot, from the row's top to the dot's middle, so the line of the row
 * before meets this dot and runs on through it. The first row has nothing above it.
 */
const LINE_IN =
	"absolute top-0 left-1/2 h-2.5 w-px -translate-x-1/2 bg-border group-first:hidden sm:h-[31px]";
const CONTENT = "col-start-2 mb-3 min-w-0 sm:col-start-3 sm:row-start-1";

export interface TimelineItemProps {
	/** When this happened, carried as the `<time>`'s machine-readable value. */
	at: Date;
	/** What the date column shows — an absolute date, a relative phrase, anything. */
	label: ReactNode;
	/**
	 * On the last row only: keep the rail running past the content as a dashed line, saying
	 * "there is more below the fold". Collapsed lists set it; expanded lists end plain.
	 */
	tailContinues?: boolean;
	children: ReactNode;
}

/**
 * One event on a vertical timeline: label column, dot on a connecting rail, then the content.
 * The rail runs from the top of each row but the first through its dot to the row's end, so it is one
 * line through every dot, and hides its tail on the last item; place rows inside a `Timeline`.
 * The event is one tab stop with the arrow keys; links and buttons in its content keep their own.
 * Its name is the `TimelineTitle` in the content, and its description is the label.
 */
export function TimelineItem({ at, label, tailContinues = false, children }: TimelineItemProps) {
	return (
		<TimelineEvent className={ROW}>
			<TimelineTime dateTime={at.toISOString()} className={cn(LABEL, "sm:text-right")}>
				{label}
			</TimelineTime>
			<div className={RAIL}>
				<span data-timeline-rail-in className={LINE_IN} aria-hidden />
				<span className={DOT_BOX} aria-hidden>
					<TimelineMarker data-timeline-dot />
				</span>
				<TimelineConnector
					data-timeline-rail
					edge={tailContinues ? "dashed" : "solid"}
					className={cn(LINE, !tailContinues && "group-last:hidden")}
				/>
			</div>
			<div className={CONTENT}>{children}</div>
		</TimelineEvent>
	);
}

/**
 * A row's placeholder while the next page loads, where that page's rows will appear: the day and
 * time, the dot on the rail, and a card with its work and a result.
 */
export function TimelineItemSkeleton() {
	return (
		<div aria-hidden data-loading-row className={ROW}>
			<div className={LABEL}>
				<Skeleton className="h-4 w-12" />
				<Skeleton className="h-3 w-10" />
			</div>
			<div className={RAIL}>
				<span data-timeline-rail-in className={LINE_IN} />
				<span className={DOT_BOX}>
					<span
						data-timeline-dot
						className="size-2.5 shrink-0 rounded-full border-2 border-background bg-muted-foreground/40"
					/>
				</span>
				<span className={cn(LINE, "w-px bg-border group-last:hidden")} />
			</div>
			<div className={CONTENT}>
				<div className="divide-y overflow-hidden rounded-xl border bg-background">
					<div className="flex flex-col gap-2 px-4 py-3">
						<Skeleton className="h-4 w-2/3" />
						<Skeleton className="h-3 w-1/4" />
					</div>
					<div className="flex items-center gap-2.5 px-4 py-3">
						<Skeleton className="size-4 rounded-full" />
						<Skeleton className="h-4 w-1/2" />
					</div>
				</div>
			</div>
		</div>
	);
}
