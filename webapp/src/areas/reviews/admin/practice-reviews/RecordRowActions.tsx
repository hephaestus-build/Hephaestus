import { useSearch } from "@tanstack/react-router";
import { CrosshairIcon, EllipsisIcon, RouteIcon } from "lucide-react";

import { cn } from "cn";
import type { RecordTableColumn } from "@/areas/reviews/practice-trace/RecordTable";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { Button } from "@/components/ui/button";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { ROW_CONTROL_FOCUS } from "@/components/ui/focus";
import { useSearchState } from "@/lib/search-params";

import {
	REQUEST_BLOCKED,
	REQUESTING,
	RequestReviewIcon,
	type RowReviewRequest,
} from "./RequestReviewAction";
import { type RecordRef, recordSelection, traceLevel } from "./review-layers";
import {
	isSameSelection,
	parseSelectionSearch,
	type ReviewSelection,
	readSelection,
	selectionSearch,
} from "./review-selection";

/** The head over the menu of a row, which `PracticeTableRow` draws from its `action`. */
export const ROW_ACTIONS_COLUMN: RecordTableColumn = {
	label: "Actions",
	srOnly: true,
	className: "w-12",
};

/** The head over the row's own "Open …" link, after the menu. */
export const ROW_OPEN_COLUMN: RecordTableColumn = {
	label: "Open",
	srOnly: true,
	className: "w-36",
};

export interface RecordRowActionsProps {
	/** The row's record, which Track makes the selection and the trace stands on. */
	record: RecordRef;
	/** The review the record came from, where the row knows it: tracking narrows to it at once. */
	reviewId?: string;
	checkId?: string;
	/** The record, after "Actions for" in the accessible name, so every row's menu differs. */
	name: string;
	/** A new review of the row's work: the third action, on rows that name a piece of work. */
	request?: RowReviewRequest;
}

/**
 * The menu every row of Reviews ends in. Track makes the row's record the one that every list
 * narrows to, or stops that. Show trace opens the record's trace over the list and tracks the record
 * too, so the lists behind the trace show what it shows. Request review asks for a new review of
 * the row's work. None of them opens the row: the row itself opens the record's sheet.
 */
export function RecordRowActions({
	record,
	reviewId,
	checkId,
	name,
	request,
}: RecordRowActionsProps) {
	const selection = recordSelection(record, { reviewId, checkId });
	return (
		<DropdownMenu>
			<DropdownMenuTrigger
				render={
					<Button
						variant="quiet"
						size="icon-sm"
						aria-label={`Actions for ${name}`}
						// `relative z-10` lifts it over a list row's stretched link. The margin takes its
						// height out of the row, so its middle meets the first line of text. A row that
						// `RecordTable` stacks keeps the height: its link is the next line.
						className={cn("relative z-10 -my-1.5 @max-2xl:my-0", ROW_CONTROL_FOCUS)}
					/>
				}
			>
				<EllipsisIcon />
			</DropdownMenuTrigger>
			<DropdownMenuContent align="end" className="w-72 whitespace-normal">
				{selection !== undefined && <TrackItem selection={selection} />}
				<DropdownMenuItem
					className={ACTION_ROW}
					render={
						<DetailStackLink
							entry={traceLevel(record)}
							single
							levelSearch={{ ...selectionSearch(selection), queue: undefined }}
						/>
					}
				>
					<RouteIcon aria-hidden className={ACTION_ICON} />
					<ActionWords
						title="Show trace"
						note="How this came about, from the work through the review to the feedback."
					/>
				</DropdownMenuItem>
				{request !== undefined && <RequestItem request={request} />}
			</DropdownMenuContent>
		</DropdownMenu>
	);
}

/** It writes the address and reads it back, so a shared link shows the same record tracked. */
function TrackItem({ selection }: { selection: ReviewSelection }) {
	const current = useSearch({
		strict: false,
		select: (search) => readSelection(parseSelectionSearch(search)),
	});
	const setSearch = useSearchState();
	const tracked = isSameSelection(current, selection);
	return (
		<DropdownMenuItem
			className={ACTION_ROW}
			onSelect={() => {
				void setSearch(
					(previous) => ({ ...previous, ...selectionSearch(tracked ? undefined : selection) }),
					{ replace: true },
				);
			}}
		>
			<CrosshairIcon aria-hidden className={ACTION_ICON} />
			{tracked ? (
				<ActionWords title="Stop tracking" note="Shows every record in the lists again." />
			) : (
				<ActionWords
					title="Track"
					note="Narrows the lists here to the records of its review or work."
				/>
			)}
		</DropdownMenuItem>
	);
}

/** It stays in the menu while it cannot ask, and says why. */
function RequestItem({ request }: { request: RowReviewRequest }) {
	const { onRequest, blocked, requesting = false } = request;
	const reason = blocked ?? (onRequest === undefined ? REQUEST_BLOCKED.kind : undefined);
	return (
		<DropdownMenuItem
			className={ACTION_ROW}
			disabled={requesting || reason !== undefined}
			onSelect={onRequest}
		>
			<RequestReviewIcon aria-hidden className={ACTION_ICON} />
			<ActionWords
				title={requesting ? REQUESTING : "Request review"}
				note={reason ?? "Asks for a new review of this work now."}
			/>
		</DropdownMenuItem>
	);
}

/** Two lines: the icon stands beside the first. */
const ACTION_ROW = "items-start";
const ACTION_ICON = "mt-0.5";

function ActionWords({ title, note }: { title: string; note: string }) {
	return (
		<span className="flex min-w-0 flex-col">
			<span>{title}</span>
			<span className="text-xs font-normal text-muted-foreground">{note}</span>
		</span>
	);
}
