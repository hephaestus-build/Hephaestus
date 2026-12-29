import { ArrowRightIcon, ListChecksIcon, XIcon } from "lucide-react";
import { type MouseEvent, type ReactElement, type ReactNode, useId, useState } from "react";

import {
	GET_STARTED_STATUS_DEFS,
	type GetStartedStatus,
} from "@/areas/workspaces/vocabulary/get-started-status-defs";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Button } from "@/components/ui/button";
import { CurrentList, CurrentListItem } from "@/components/ui/current-list";
import { InlineLink } from "@/components/ui/inline-link";
import {
	ItemGroup,
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemTitle,
} from "@/components/ui/item";
import {
	Popover,
	PopoverClose,
	PopoverContent,
	PopoverDescription,
	PopoverTitle,
	PopoverTrigger,
} from "@/components/ui/popover";
import { Skeleton } from "@/components/ui/skeleton";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";

/** One step to first value. Its status is a fact from the server, so it changes by itself. */
export interface GetStartedSetupRow {
	id: string;
	title: string;
	status: GetStartedStatus;
	/** What stands now, in the server's words. */
	summary: ReactNode;
	/** The facts under the summary, such as what starts a review. */
	notes?: ReactNode;
	/** The one way on: a link to the page that changes it, or a button. Absent once there is nothing to do. */
	action?: ReactElement;
	/** The page that Continue opens for this step, where the reader can take it now. */
	continueTo?: ReactElement;
}

/** A way to learn a part of Hephaestus. It never holds the list open. */
export interface GetStartedLearnRow {
	id: string;
	title: string;
	summary: string;
	/** The control the title is: a link to a page. */
	render: ReactElement;
}

/** The one way on that Continue takes. */
export interface GetStartedNext {
	/** The row it leads from, which the list marks as the current step. */
	rowId: string;
	/** What it leads to, said above the button and in its name. */
	about: string;
	/** The control Continue is: a link to the step's page. */
	render: ReactElement;
}

/** The retry of a read that failed. */
interface GetStartedFailure {
	onRetry: () => void;
	pending: boolean;
}

/** The list's facts, not yet, or a read that failed. */
export type GetStartedState =
	| { status: "loading" }
	| ({ status: "error" } & GetStartedFailure)
	| {
			status: "ready";
			setup: readonly GetStartedSetupRow[];
			learn: readonly GetStartedLearnRow[];
			/** The step Continue leads to; absent when nothing waits. */
			next?: GetStartedNext;
			/** The read of one step failed: the other rows stay, and the list does not count as done. */
			failure?: GetStartedFailure;
	  };

/** How many setup steps are done, once the list knows every step and has any. */
export function getStartedProgress(
	state: GetStartedState,
): { done: number; total: number } | undefined {
	if (state.status !== "ready" || state.failure !== undefined || state.setup.length === 0) {
		return undefined;
	}
	return {
		done: state.setup.filter((row) => row.status === "done").length,
		total: state.setup.length,
	};
}

/** Every setup step is done: the list has nothing left to hold it open. */
export function getStartedDone(state: GetStartedState): boolean {
	return (
		state.status === "ready" &&
		state.failure === undefined &&
		state.setup.every((row) => row.status === "done")
	);
}

export interface GetStartedProps {
	state: GetStartedState;
	/** The full Get started page, which also holds the AI choice and the accounts. */
	pageLink: ReactElement;
	/** Takes Get started out of the sidebar and the narrow line. The Get started page shows it again. */
	onHide: () => void;
}

/**
 * The reader's steps to their first practice review, behind a button that the app shell places in
 * the sidebar's footer on a wide window: in the sidebar's own column, so it never covers the page.
 * A standard non-modal popover holds the compact list: it positions, sizes and moves focus itself,
 * closes on Escape or a press outside, and gives focus back to the button. Following any link in it
 * closes it, because the link leads somewhere.
 */
export function GetStarted({ state, pageLink, onHide }: GetStartedProps) {
	const [open, setOpen] = useState(false);
	const focusPage = useFocusOnLeave("main-content");
	const progress = getStartedProgress(state);
	const count = progress === undefined ? undefined : `${progress.done} of ${progress.total}`;
	const next = state.status === "ready" ? state.next : undefined;
	const closeOnLink = (event: MouseEvent<HTMLElement>) => {
		if (event.target instanceof Element && event.target.closest("a[href]")) {
			setOpen(false);
		}
	};
	return (
		<Popover open={open} onOpenChange={setOpen}>
			<PopoverTrigger
				ref={focusPage}
				render={
					<Button
						variant="outline"
						size="sm"
						className="w-full justify-start"
						// The visible words first, so a voice command that reads them finds it (WCAG 2.5.3).
						aria-label={count === undefined ? "Get started" : `Get started ${count} done`}
					/>
				}
			>
				<ListChecksIcon aria-hidden />
				{/* A sidebar collapsed to icons keeps the icon; the name keeps the words. */}
				<span className="group-data-[collapsible=icon]:sr-only">
					Get started{" "}
					{count !== undefined && <span className="text-muted-foreground">{count}</span>}
				</span>
			</PopoverTrigger>
			<PopoverContent
				side="right"
				align="end"
				// The room that UI SDK measures beside the button, so the list scrolls inside it.
				className="max-h-(--available-height) w-96 max-w-(--available-width) overflow-y-auto"
				onClickCapture={closeOnLink}
			>
				<div className="flex items-start justify-between gap-2">
					<div className="flex min-w-0 flex-col gap-0.5">
						<PopoverTitle className="text-base">Get started</PopoverTitle>
						{count !== undefined && <PopoverDescription>{count} done</PopoverDescription>}
					</div>
					<PopoverClose
						render={<Button variant="ghost" size="icon-sm" aria-label="Close Get started" />}
					>
						<XIcon aria-hidden />
					</PopoverClose>
				</div>
				<GetStartedList state={state} />
				<div className="flex flex-col gap-2 border-t pt-2.5">
					{next !== undefined && (
						<p className="text-sm text-muted-foreground">
							Next: <span className="text-foreground">{next.about}</span>
						</p>
					)}
					<div className="flex flex-wrap items-center justify-between gap-2">
						<InlineLink render={pageLink} size="sm">
							All of Get started
						</InlineLink>
						<div className="flex items-center gap-2">
							<Button
								variant="quiet"
								size="sm"
								ref={focusPage}
								onClick={() => {
									setOpen(false);
									onHide();
								}}
							>
								Hide
							</Button>
							{next !== undefined && (
								<Button
									size="sm"
									render={next.render}
									// The visible word first, then what it leads to (WCAG 2.5.3).
									aria-label={`Continue: ${next.about}`}
								>
									Continue
									<ArrowRightIcon aria-hidden className="rtl:rotate-180" />
								</Button>
							)}
						</div>
					</div>
				</div>
			</PopoverContent>
		</Popover>
	);
}

export interface GetStartedEntryProps {
	state: GetStartedState;
	/** The full Get started page. */
	pageLink: ReactElement;
	onHide: () => void;
}

/**
 * Get started on a narrow window: one line in the page's flow that links to the full Get started
 * page, so nothing floats over the page or over a panel.
 */
export function GetStartedEntry({ state, pageLink, onHide }: GetStartedEntryProps) {
	const focusPage = useFocusOnLeave("main-content");
	const progress = getStartedProgress(state);
	return (
		<div className="flex items-center justify-between gap-2 rounded-lg border bg-card px-3 py-2 text-sm">
			<InlineLink render={pageLink} tone="action">
				<ListChecksIcon aria-hidden className="size-4 shrink-0" />
				Get started{" "}
				{progress !== undefined && (
					<span className="font-normal text-muted-foreground">
						{progress.done} of {progress.total} done
					</span>
				)}
				<ArrowRightIcon aria-hidden className="size-3.5 shrink-0 rtl:rotate-180" />
			</InlineLink>
			<Button
				variant="ghost"
				size="icon-sm"
				ref={focusPage}
				aria-label="Hide Get started"
				onClick={onHide}
			>
				<XIcon aria-hidden />
			</Button>
		</div>
	);
}

/** The rows of Get started: what the sidebar popover and the Get started page both show. */
export function GetStartedList({ state }: { state: GetStartedState }) {
	if (state.status === "loading") {
		return (
			<div className="flex flex-col gap-3" aria-hidden>
				<Skeleton className="h-4 w-24" />
				<Skeleton className="h-14 w-full" />
				<Skeleton className="h-14 w-full" />
			</div>
		);
	}
	if (state.status === "error") {
		return (
			<ReadFailure failure={state}>
				Your next steps could not load. Your pages work as before.
			</ReadFailure>
		);
	}
	const { setup, learn, failure } = state;
	const current = state.next?.rowId;
	return (
		<div className="flex flex-col gap-3">
			{getStartedDone(state) && (
				<p className="text-muted-foreground">
					{setup.length === 0 ? "Nothing to set up here." : "Every step is done."}
				</p>
			)}
			{setup.length > 0 && (
				<RowGroup currentId={current} title="Set up">
					{setup.map((row) => (
						<SetupRow key={row.id} row={row} />
					))}
				</RowGroup>
			)}
			{failure !== undefined && (
				<ReadFailure failure={failure}>
					One of your steps could not load. The others work as before.
				</ReadFailure>
			)}
			{learn.length > 0 && (
				<RowGroup currentId={current} title="Learn">
					{learn.map((row) => (
						<LearnRow key={row.id} row={row} />
					))}
				</RowGroup>
			)}
		</div>
	);
}

function ReadFailure({ failure, children }: { failure: GetStartedFailure; children: ReactNode }) {
	return (
		<div className="flex flex-col items-start gap-2">
			<p className="text-muted-foreground">{children}</p>
			<Button variant="outline" size="sm" pending={failure.pending} onClick={failure.onRetry}>
				{failure.pending ? "Retrying…" : "Try again"}
			</Button>
		</div>
	);
}

function RowGroup({
	title,
	children,
	currentId,
}: {
	title: string;
	children: ReactNode;
	currentId?: string;
}) {
	const headingId = useId();
	return (
		<div className="flex flex-col gap-1.5">
			<h3 id={headingId} className="text-sm font-medium text-muted-foreground">
				{title}
			</h3>
			<CurrentList
				currentId={currentId}
				kind="step"
				render={<ItemGroup variant="outline" render={<ol aria-labelledby={headingId} />} />}
			>
				{children}
			</CurrentList>
		</div>
	);
}

/** The row that Continue leads from: the current step, marked as the start card marked its next part. */
function NextMark() {
	return <span className="text-xs font-medium text-highlight">Next</span>;
}

function SetupRow({ row }: { row: GetStartedSetupRow }) {
	return (
		<CurrentListItem
			itemId={row.id}
			render={<Item render={<li />} variant="row" className="items-start" />}
		>
			{({ current }) => (
				<>
					<ItemContent className="min-w-0 basis-48">
						<ItemTitle>{row.title}</ItemTitle>
						<ItemDescription>{row.summary}</ItemDescription>
						{row.notes !== undefined && (
							<div className="flex flex-col gap-2 text-sm text-muted-foreground">{row.notes}</div>
						)}
						{row.action !== undefined && <div className="pt-1">{row.action}</div>}
					</ItemContent>
					<ItemActions>
						{current && <NextMark />}
						<StatusBadge def={definitionFor(GET_STARTED_STATUS_DEFS, row.status)} />
					</ItemActions>
				</>
			)}
		</CurrentListItem>
	);
}

function LearnRow({ row }: { row: GetStartedLearnRow }) {
	const summaryId = useId();
	return (
		<CurrentListItem
			itemId={row.id}
			render={<Item render={<li />} variant="row" className="items-start" />}
		>
			{({ current }) => (
				<>
					<ItemContent className="min-w-0 basis-48">
						<ItemTitle>
							{/* The arrow says the title leads somewhere, as the steps' own links do. */}
							<InlineLink render={row.render} aria-describedby={summaryId} tone="action">
								{row.title}
								<ArrowRightIcon aria-hidden className="size-3.5 shrink-0 rtl:rotate-180" />
							</InlineLink>
						</ItemTitle>
						<ItemDescription id={summaryId}>{row.summary}</ItemDescription>
					</ItemContent>
					{current && (
						<ItemActions>
							<NextMark />
						</ItemActions>
					)}
				</>
			)}
		</CurrentListItem>
	);
}
