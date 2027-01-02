import { useSearch } from "@tanstack/react-router";
import { CrosshairIcon, EllipsisIcon, RouteIcon } from "lucide-react";
import { useId } from "react";

import { cn } from "cn";
import type { RecordTableColumn } from "@/areas/reviews/runs/RecordTable";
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
import { STARTS_REVIEW } from "@/modules/platform/navigation/shared/open-confirmation";

import { type RecordRef } from "@/domain/reviews/review-runs";
import {
	REQUEST_BLOCKED,
	REQUESTING,
	RequestReviewIcon,
	type RowReviewRequest,
} from "./RequestReviewAction";
import { recordSelection, traceLevel } from "./review-layers";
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
	/**
	 * The id of the row's own record. It is not always the tracked one: a problem tracks its Check,
	 * and one Check can have several problems.
	 */
	rowId: string;
	/** The record that Track makes the selection and that the trace stands on. */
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
	rowId,
	record,
	reviewId,
	checkId,
	name,
	request,
}: RecordRowActionsProps) {
	const selection = recordSelection(record, { reviewId, checkId });
	// The address holds the tracked record, so a shared link shows the same one tracked.
	const current = useSearch({
		strict: false,
		select: (search) => readSelection(parseSelectionSearch(search)),
	});
	const tracked = selection !== undefined && isSameSelection(current, selection);
	// The same id when a list draws the row again, so a level that closes finds the menu of its row
	// (`DetailDrawerStack`). UI SDK names the menu from a trigger id of its own, so the menu is named here.
	const triggerId = `row-actions-${rowId}`;
	return (
		<DropdownMenu>
			<DropdownMenuTrigger
				render={
					<Button
						id={triggerId}
						variant="quiet"
						size="icon-sm"
						// The fill of a tracked row says nothing to a screen reader, so the name says it.
						aria-label={`Actions for ${name}${tracked ? ", tracked" : ""}`}
						// `relative z-10` lifts it over a list row's stretched link. The margin takes its
						// height out of the row, so its middle meets the first line of text. A row that
						// `RecordTable` stacks keeps the height, at the end of the line of its link.
						className={cn("relative z-10 -my-1.5 @max-2xl:my-0", ROW_CONTROL_FOCUS)}
					/>
				}
			>
				<EllipsisIcon />
			</DropdownMenuTrigger>
			<DropdownMenuContent
				align="end"
				aria-labelledby={triggerId}
				className="w-72 whitespace-normal"
			>
				{selection !== undefined && <TrackItem selection={selection} tracked={tracked} />}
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

function TrackItem({ selection, tracked }: { selection: ReviewSelection; tracked: boolean }) {
	const setSearch = useSearchState();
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
				<ActionWords
					title="Stop tracking"
					note="The lists no longer narrow to its review or work. Filters stay."
				/>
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
	const reasonId = useId();
	return (
		<>
			<DropdownMenuItem
				className={ACTION_ROW}
				disabled={requesting || reason !== undefined}
				aria-describedby={reason === undefined ? undefined : reasonId}
				data-agent-confirm={STARTS_REVIEW}
				onSelect={onRequest}
			>
				<RequestReviewIcon aria-hidden className={ACTION_ICON} />
				<ActionWords
					title={requesting ? REQUESTING : "Request review"}
					note={reason === undefined ? "Asks for a new review of this work now." : undefined}
				/>
			</DropdownMenuItem>
			{/* Outside the item, which fades as a whole while it cannot ask: the reason stays readable. */}
			{reason !== undefined && (
				<div id={reasonId} className={cn(ACTION_NOTE, "-mt-1 px-2 ps-8 pb-1.5")}>
					{reason}
				</div>
			)}
		</>
	);
}

/** Two lines: the icon stands beside the first. */
const ACTION_ROW = "items-start";
const ACTION_ICON = "mt-0.5";
const ACTION_NOTE = "text-xs font-normal text-muted-foreground";

function ActionWords({ title, note }: { title: string; note?: string }) {
	return (
		<span className="flex min-w-0 flex-col">
			<span>{title}</span>
			{note !== undefined && <span className={ACTION_NOTE}>{note}</span>}
		</span>
	);
}
