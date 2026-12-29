import { RouteIcon } from "lucide-react";

import { cn } from "cn";
import type { RecordTableColumn } from "@/areas/reviews/practice-trace/RecordTable";
import { type InfoLine, InfoLines, InfoTip } from "@/components/patterns/content/InfoTip";
import { buttonVariants } from "@/components/ui/button";
import { ROW_CONTROL_FOCUS } from "@/components/ui/focus";
import { RecordTraceLink } from "./ReviewSelectionBar";

import {
	RequestReviewIcon,
	RequestReviewAction,
	type RowReviewRequest,
} from "./RequestReviewAction";
import { type RecordRef, recordSelection } from "./review-layers";
import { selectionSearch } from "./review-selection";
import { ReviewSelectToggle, TrackIcon } from "./ReviewSelectToggle";

/** Trace's icon, on the row's button and in front of Trace's line under the (i). */
const TraceIcon = RouteIcon;

/**
 * What each of a row's controls does, one line each, under the actions column's (i). Each line leads
 * with its button's icon, so the reader sees which button it explains.
 */
const ROW_ACTION_LINES: readonly InfoLine[] = [
	{
		term: "Track",
		icon: TrackIcon,
		text: "filters the lists to this review or work. Select Track again to clear the filter.",
	},
	{
		term: "Trace",
		icon: TraceIcon,
		text: "shows how this record came about, from the work through the review to the feedback.",
	},
];

const REQUEST_REVIEW_LINE: InfoLine = {
	term: "Request review",
	icon: RequestReviewIcon,
	text: "asks for a new review of the row’s work now.",
};

/**
 * The head over a record table's actions column, which `PracticeTableRow` draws from its `action`:
 * the row's controls stand in a column of their own, apart from the facts the row opens on, wide
 * enough for Track, Trace and Request review side by side. Its (i) says what each does; `request`
 * adds Request review's line, for a table whose rows offer it.
 */
export function rowActionsColumn({
	request = false,
}: { request?: boolean } = {}): RecordTableColumn {
	return {
		label: "Actions",
		className: request ? "w-28 @5xl:w-64" : "w-28 @5xl:w-52",
		info: (
			<InfoTip label="About the row actions">
				<InfoLines
					lines={request ? [...ROW_ACTION_LINES, REQUEST_REVIEW_LINE] : ROW_ACTION_LINES}
				/>
			</InfoTip>
		),
	};
}

/** The head over the row's own "Open …" link, after the actions. */
export const ROW_OPEN_COLUMN: RecordTableColumn = {
	label: "Open",
	srOnly: true,
	className: "w-36",
};

export interface RecordRowActionsProps {
	workspaceSlug?: string;
	traceAvailable?: boolean;
	/** The row's record, which Track makes the selection and Trace opens the trace of. */
	record: RecordRef;
	/** The review the record came from, where the row knows it: tracking narrows to it at once. */
	reviewId?: string;
	resultId?: string;
	/** The record, after "Track" and "Trace" in the accessible names, so every row's pair differs. */
	name: string;
	/** A new review of the row's work, requested: the third action, on rows that name a piece of work. */
	request?: RowReviewRequest;
}

/** Track narrows the lists. Trace opens the full review or follows the record back to its source. */
export function RecordRowActions({
	workspaceSlug,
	traceAvailable = true,
	record,
	reviewId,
	resultId,
	name,
	request,
}: RecordRowActionsProps) {
	const selection = recordSelection(record, { reviewId, resultId });
	return (
		<span className="inline-flex flex-wrap items-center gap-1.5">
			{selection !== undefined && <ReviewSelectToggle selection={selection} name={name} />}
			{traceAvailable && (
				<RecordTraceLink
					workspaceSlug={workspaceSlug}
					record={record}
					levelSearch={{ ...selectionSearch(selection), queue: undefined }}
					aria-label={`Trace ${name}`}
					title="Trace"
					className={cn(buttonVariants({ variant: "outline", size: "default" }), ROW_CONTROL_FOCUS)}
				>
					<TraceIcon aria-hidden data-icon="inline-start" />
					Trace
				</RecordTraceLink>
			)}
			{request !== undefined && <RequestReviewAction request={request} />}
		</span>
	);
}
