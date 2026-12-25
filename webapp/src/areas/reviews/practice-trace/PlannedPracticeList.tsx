import type { ReactElement, ReactNode } from "react";

import { cn } from "cn";
import type { ReviewPractice } from "@/api/types.gen";
import { PERSONAL_OUTCOMES } from "@/areas/reviews/vocabulary/review-content-state";
import { InlineLink } from "@/components/common/InlineLink";
import { definitionFor } from "@/components/common/status-def";
import { type Outcome, OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import {
	REVIEW_PRACTICE_STATUS_DEFS,
	type ReviewPracticeStatus,
} from "@/components/practice-vocabulary/review-status-defs";
import { StatusLabel } from "@/components/practice-vocabulary/StatusTooltip";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { durationText } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";

import { outcomeCounts } from "./review-saw";

export interface PlannedPractice extends Pick<
	ReviewPractice,
	"practiceSlug" | "practiceName" | "status" | "results"
> {
	/** What the counts do not say, as a sentence: why there is no observation, or that an earlier review made it. */
	reason: string | null;
	/** The model calls that named this practice. `null` when nobody counted them for it. */
	calls: number | null;
	/** When it started, counted from the request for the review. `null` when it did not run, and when no start is stored. */
	startedMs: number | null;
	/** How long it took. `null` until it ends, and when no length is stored. */
	durationMs: number | null;
	/** What else a reader can do or read about this practice: how to repair it, or the error of its run. */
	detail?: ReactNode;
}

/** Work that the review does once for all practices, so no practice may count it as its own. */
export interface SharedStep {
	label: string;
	startedMs: number;
	/** `null` while it runs. */
	durationMs: number | null;
}

export interface PlannedPracticeListProps {
	/** Every practice that the review planned, also those that never started. */
	practices: PlannedPractice[];
	sharedSteps?: SharedStep[];
	/** From the request for the review to its end, or to now while it runs. */
	elapsedMs: number;
	/** What an empty cell of a practice means, where it can mean more than a value that is not stored. */
	emptyCells?: string;
	/** The link that opens a practice. Without it, its name is plain text. */
	practiceLink?: (practiceSlug: string) => ReactElement;
	/** The link that opens the observations behind one count. Without it, the counts are plain text. */
	outcomeLink?: (practiceSlug: string, outcome: Outcome) => ReactElement;
	/** The link that opens the problems of a practice, shown where it has an observation that is not met. */
	problemsLink?: (practiceSlug: string) => ReactElement;
}

type ListLinks = Pick<PlannedPracticeListProps, "practiceLink" | "outcomeLink" | "problemsLink">;

/** What needs an explanation comes first, and what went to plan comes last. */
const STATUS_ORDER: readonly ReviewPracticeStatus[] = [
	"FAILED",
	"WITHHELD",
	"RUNNING",
	"READY",
	"QUEUED",
	"DONE",
];

const NO_STEPS: SharedStep[] = [];

/** The practice stays in view while the other columns scroll on a phone. */
const PRACTICE_CELL = "sticky left-0 z-20 bg-card text-foreground";

interface Columns {
	calls: boolean;
	times: boolean;
}

/**
 * Each planned practice of a review once, under its status, with its observation or the reason why
 * there is none. Time is a column of this list and not a chart of its own: a practice that never
 * started has no bar, and a chart would leave it out.
 */
export function PlannedPracticeList({
	practices,
	sharedSteps = NO_STEPS,
	elapsedMs,
	emptyCells = "An empty cell means that the practice has not run, or that the value is not stored.",
	...links
}: PlannedPracticeListProps) {
	if (practices.length === 0) {
		return <p className="text-sm text-muted-foreground">This review planned no practice.</p>;
	}
	// A column that nothing can fill is left out.
	const columns: Columns = {
		calls: practices.some((practice) => practice.calls !== null),
		times: [...practices, ...sharedSteps].some(
			(entry) => entry.startedMs !== null || entry.durationMs !== null,
		),
	};
	const columnCount = 2 + (columns.calls ? 1 : 0) + (columns.times ? 2 : 0);
	const known = new Set<string>(STATUS_ORDER);
	const groups = [
		...STATUS_ORDER.map((status) => practices.filter((practice) => practice.status === status)),
		// A newer server can send a status that this build does not name.
		practices.filter((practice) => !known.has(practice.status)),
	].filter((group) => group.length > 0);

	return (
		<div className="flex min-w-0 flex-col gap-2">
			<div className="rounded-md bg-card">
				<Table
					bordered
					aria-label="Every planned practice"
					className="min-w-120"
					containerClassName="@container"
				>
					<TableHeader>
						<TableRow variant="static">
							<TableHead scope="col" className="sticky left-0 z-20 min-w-32 bg-card">
								Practice
							</TableHead>
							<TableHead scope="col" className="min-w-36">
								Observation
							</TableHead>
							{columns.calls && (
								<TableHead scope="col" numeric className="text-right">
									Model calls
								</TableHead>
							)}
							{columns.times && (
								<>
									<TableHead scope="col" numeric className="text-right">
										Length
									</TableHead>
									<TableHead scope="col" className="w-2/5 min-w-40">
										When
									</TableHead>
								</>
							)}
						</TableRow>
					</TableHeader>
					{groups.map((group) => (
						<StatusGroup
							key={group[0]?.status}
							practices={group}
							columns={columns}
							columnCount={columnCount}
							elapsedMs={elapsedMs}
							links={links}
						/>
					))}
					{sharedSteps.length > 0 && (
						<TableBody>
							<GroupHeading columnCount={columnCount}>Once for all practices</GroupHeading>
							{sharedSteps.map((step) => (
								<TableRow key={step.label} variant="static">
									<TableHead
										scope="row"
										variant="body"
										className={cn(PRACTICE_CELL, "font-normal")}
									>
										{step.label}
									</TableHead>
									<TableCell />
									{columns.calls && <TableCell />}
									<TimeCells
										startedMs={step.startedMs}
										durationMs={step.durationMs}
										running={step.durationMs === null}
										elapsedMs={elapsedMs}
									/>
								</TableRow>
							))}
						</TableBody>
					)}
				</Table>
			</div>
			<p className="text-xs text-pretty text-muted-foreground">
				{columns.times &&
					`The When column covers ${durationText(elapsedMs / 1000)} from the request for this review. `}
				{practices.some(
					(practice) =>
						(columns.times && practice.startedMs === null) ||
						(columns.calls && practice.calls === null),
				) && `${emptyCells} `}
				{practices.some((practice) => practice.status === "WITHHELD") &&
					"Withheld here means that Hephaestus did not review the practice. It says nothing about feedback. "}
				{practices.some((practice) => practice.results === null) && PERSONAL_OUTCOMES}
			</p>
		</div>
	);
}

function GroupHeading({ columnCount, children }: { columnCount: number; children: ReactNode }) {
	return (
		<TableRow variant="static">
			{/* `border-t`: a body's last row has no border, so the line above a group is the heading's. */}
			<th
				scope="rowgroup"
				colSpan={columnCount}
				className="border-t bg-sidebar px-2 py-1.5 text-left font-medium text-pretty"
			>
				{/* Pinned like the practice names, and no wider than what a phone shows of the table. */}
				<div className="sticky left-2 w-fit max-w-[calc(100cqw-1rem)]">{children}</div>
			</th>
		</TableRow>
	);
}

function StatusGroup({
	practices,
	columns,
	columnCount,
	elapsedMs,
	links,
}: {
	practices: PlannedPractice[];
	columns: Columns;
	columnCount: number;
	elapsedMs: number;
	links: ListLinks;
}) {
	const [first] = practices;
	if (first === undefined) {
		return null;
	}
	const def = definitionFor(REVIEW_PRACTICE_STATUS_DEFS, first.status);
	const sharedReason =
		practices.length > 1 && practices.every((practice) => practice.reason === first.reason)
			? first.reason
			: null;
	return (
		<TableBody>
			<GroupHeading columnCount={columnCount}>
				<StatusLabel def={{ ...def, label: `${def.label} (${formatNumber(practices.length)})` }} />
				{sharedReason !== null && (
					<span className="block font-normal text-muted-foreground">{sharedReason}</span>
				)}
			</GroupHeading>
			{practices.map((practice) => (
				<TableRow key={practice.practiceSlug} variant="static">
					<TableHead scope="row" variant="body" className={PRACTICE_CELL}>
						{links.practiceLink === undefined ? (
							practice.practiceName
						) : (
							<InlineLink render={links.practiceLink(practice.practiceSlug)}>
								{practice.practiceName}
							</InlineLink>
						)}
					</TableHead>
					<TableCell className="align-top whitespace-normal">
						<Observations practice={practice} links={links} />
						{sharedReason === null && practice.reason !== null && (
							<span className="block text-pretty text-muted-foreground">{practice.reason}</span>
						)}
						{practice.detail}
					</TableCell>
					{columns.calls && (
						<TableCell numeric className="text-right align-top">
							{practice.calls !== null && formatNumber(practice.calls)}
						</TableCell>
					)}
					{columns.times && (
						<TimeCells
							startedMs={practice.startedMs}
							durationMs={practice.durationMs}
							running={practice.status === "RUNNING" && practice.durationMs === null}
							elapsedMs={elapsedMs}
						/>
					)}
				</TableRow>
			))}
		</TableBody>
	);
}

/** One observation says its outcome. A practice that read several files says how many had each. */
function Observations({
	practice: { practiceSlug, practiceName, status, results, reason },
	links: { outcomeLink, problemsLink },
}: {
	practice: PlannedPractice;
	links: ListLinks;
}) {
	const counts = results === null ? [] : outcomeCounts({ results });
	if (counts.length === 0) {
		if (status === "DONE") {
			if (results === null) {
				return "Private";
			}
			// The reason says why there is none, or that nobody knows whether there was one.
			return reason === null ? "No observation" : null;
		}
		const stopped = status === "FAILED" || status === "WITHHELD";
		return stopped && reason === null ? "No reason is given." : null;
	}
	const single = counts.length === 1 && counts[0]?.n === 1;
	return (
		<span className="flex flex-wrap gap-x-3 gap-y-1">
			{counts.map(({ outcome, text }) => {
				const def = definitionFor(OUTCOME_DEFS, outcome);
				const label = single ? def.label : text;
				return outcomeLink === undefined ? (
					<StatusLabel key={outcome} def={{ ...def, label }} />
				) : (
					<InlineLink
						key={outcome}
						tone="count"
						// The same count can stand on several rows, so a link also names its practice.
						aria-label={`${label}, ${practiceName}`}
						render={outcomeLink(practiceSlug, outcome)}
					>
						<StatusLabel def={{ ...def, label }} />
					</InlineLink>
				);
			})}
			{problemsLink !== undefined && counts.some(({ outcome }) => outcome === "NOT_MET") && (
				<InlineLink
					aria-label={`View problems, ${practiceName}`}
					render={problemsLink(practiceSlug)}
				>
					View problems
				</InlineLink>
			)}
		</span>
	);
}

function TimeCells({
	startedMs,
	durationMs,
	running,
	elapsedMs,
}: Pick<PlannedPractice, "startedMs" | "durationMs"> & { running: boolean; elapsedMs: number }) {
	const lengthMs = running && startedMs !== null ? Math.max(0, elapsedMs - startedMs) : durationMs;
	const start = startedMs !== null && `Started after ${durationText(startedMs / 1000)}`;
	return (
		<>
			<TableCell numeric className="text-right align-top">
				{lengthMs !== null && `${durationText(lengthMs / 1000)}${running ? " so far" : ""}`}
			</TableCell>
			<TableCell className="align-top">
				{startedMs === null || lengthMs === null ? (
					start
				) : (
					<>
						<span className="sr-only">{start}</span>
						<TimeBar startedMs={startedMs} lengthMs={lengthMs} elapsedMs={elapsedMs} />
					</>
				)}
			</TableCell>
		</>
	);
}

function TimeBar({
	startedMs,
	lengthMs,
	elapsedMs,
}: {
	startedMs: number;
	lengthMs: number;
	elapsedMs: number;
}) {
	const percent = (ms: number) => `${Math.min(100, (ms / Math.max(1, elapsedMs)) * 100)}%`;
	return (
		<span aria-hidden className="relative my-1 block h-3 overflow-hidden rounded-sm bg-muted">
			<span
				className="absolute inset-y-0 start-(--bar-start) w-(--bar-length) min-w-0.5 rounded-sm bg-muted-foreground"
				style={{ "--bar-start": percent(startedMs), "--bar-length": percent(lengthMs) }}
			/>
		</span>
	);
}
