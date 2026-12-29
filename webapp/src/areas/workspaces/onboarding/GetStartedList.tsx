import { ArrowRightIcon } from "lucide-react";
import { type ReactElement, type ReactNode, useId } from "react";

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
import { Skeleton } from "@/components/ui/skeleton";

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
	/** The reader can take this step now: it waits for no other step and for no one else. */
	ready?: boolean;
}

/** A way to learn a part of Hephaestus. It never holds the list open. */
export interface GetStartedLearnRow {
	id: string;
	title: string;
	summary: string;
	/** The control the title is: a link to a page. */
	render: ReactElement;
}

/** The step to take first. */
export interface GetStartedNext {
	/** The row that the list marks as the current step. */
	rowId: string;
	/** What the sidebar says of it. */
	about: string;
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
			/** Absent when nothing waits. */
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

/** A new member's steps to their first practice review, and what they can learn on the way. */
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
			{/* A step that is open on this page, but not in this list, still counts. */}
			{getStartedDone(state) && state.next === undefined && (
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

/** The step to take first. */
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
