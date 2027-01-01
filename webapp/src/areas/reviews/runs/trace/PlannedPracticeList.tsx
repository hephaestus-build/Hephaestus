import type { ReactElement, ReactNode } from "react";

import type { ReviewPractice } from "@/api/types.gen";
import { PERSONAL_OUTCOMES } from "@/areas/reviews/vocabulary/review-content-state";
import { definitionFor } from "@/components/patterns/status/status-def";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { StatusLabel } from "@/domain/learning/StatusTooltip";
import { type Outcome, OUTCOME_DEFS } from "@/domain/reviews/outcome-defs";
import {
	REVIEW_PRACTICE_STATUS_DEFS,
	type ReviewPracticeStatus,
	WITHHELD_NEEDS_ACTION_DEF,
} from "@/domain/reviews/review-status-defs";
import { formatNumber } from "@/lib/numbers";

import { outcomeCounts } from "./review-saw";

export interface PlannedPractice extends Pick<
	ReviewPractice,
	"practiceSlug" | "practiceName" | "status" | "checks"
> {
	/** What the counts do not say, as a sentence: why there is no check, or that an earlier review made it. */
	reason: string | null;
	/** That the practice stays withheld until somebody acts. Such practices stand apart from the other withheld ones. */
	needsAction?: boolean;
	/** What else a reader can open or read about this practice. */
	detail?: ReactNode;
}

export interface PlannedPracticeListProps {
	/** Every practice that the review planned, also those that never started. */
	practices: PlannedPractice[];
	/** The link that opens a practice. Without it, its name is plain text. */
	practiceLink?: (practiceSlug: string) => ReactElement;
	/** The link that opens the checks behind one count. Without it, the counts are plain text. */
	outcomeLink?: (practiceSlug: string, outcome: Outcome) => ReactElement;
	/** The link that opens the problems of a practice, shown where it has a check that is not met. */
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

/** Each planned practice of a review once, under its status, with its check or the reason why there is none. */
export function PlannedPracticeList({ practices, ...links }: PlannedPracticeListProps) {
	if (practices.length === 0) {
		return <p className="text-sm text-muted-foreground">This review planned no practice.</p>;
	}
	const known = new Set<string>(STATUS_ORDER);
	const groups = [
		...STATUS_ORDER.flatMap((status) => {
			const own = practices.filter((practice) => practice.status === status);
			return [
				own.filter((practice) => practice.needsAction === true),
				own.filter((practice) => practice.needsAction !== true),
			];
		}),
		// A newer server can send a status that this build does not name.
		practices.filter((practice) => !known.has(practice.status)),
	].filter((group) => group.length > 0);

	return (
		<div className="flex min-w-0 flex-col gap-2">
			<div className="rounded-md bg-card">
				<Table bordered aria-label="Every planned practice">
					<TableHeader>
						<TableRow variant="static">
							<TableHead scope="col" className="min-w-32">
								Practice
							</TableHead>
							<TableHead scope="col" className="min-w-36">
								Check
							</TableHead>
						</TableRow>
					</TableHeader>
					{groups.map((group) => (
						<StatusGroup
							key={(group[0]?.status ?? "") + (group[0]?.needsAction === true ? "-action" : "")}
							practices={group}
							links={links}
						/>
					))}
				</Table>
			</div>
			<p className="text-xs text-pretty text-muted-foreground">
				{practices.some((practice) => practice.status === "WITHHELD") &&
					"Withheld here means that Hephaestus did not review the practice. It says nothing about feedback. "}
				{practices.some((practice) => practice.checks === null) && PERSONAL_OUTCOMES}
			</p>
		</div>
	);
}

function GroupHeading({ children }: { children: ReactNode }) {
	return (
		<TableRow variant="static">
			{/* `border-t`: a body's last row has no border, so the line above a group is the heading's. */}
			<th
				scope="rowgroup"
				colSpan={2}
				className="border-t bg-sidebar px-2 py-1.5 text-left font-medium text-pretty"
			>
				{children}
			</th>
		</TableRow>
	);
}

function StatusGroup({ practices, links }: { practices: PlannedPractice[]; links: ListLinks }) {
	const [first] = practices;
	if (first === undefined) {
		return null;
	}
	const def =
		first.needsAction === true
			? WITHHELD_NEEDS_ACTION_DEF
			: definitionFor(REVIEW_PRACTICE_STATUS_DEFS, first.status);
	const sharedReason =
		practices.length > 1 && practices.every((practice) => practice.reason === first.reason)
			? first.reason
			: null;
	return (
		<TableBody>
			<GroupHeading>
				<StatusLabel def={{ ...def, label: `${def.label} (${formatNumber(practices.length)})` }} />
				{sharedReason !== null && (
					<span className="block font-normal text-muted-foreground">{sharedReason}</span>
				)}
			</GroupHeading>
			{practices.map((practice) => (
				<TableRow key={practice.practiceSlug} variant="static">
					<TableHead scope="row" variant="body" className="text-foreground">
						{links.practiceLink === undefined ? (
							practice.practiceName
						) : (
							<InlineLink render={links.practiceLink(practice.practiceSlug)}>
								{practice.practiceName}
							</InlineLink>
						)}
					</TableHead>
					<TableCell className="align-top whitespace-normal">
						<Checks practice={practice} links={links} />
						{sharedReason === null && practice.reason !== null && (
							<span className="block text-pretty text-muted-foreground">{practice.reason}</span>
						)}
						{practice.detail}
					</TableCell>
				</TableRow>
			))}
		</TableBody>
	);
}

/** One check says its outcome. A practice that read several files says how many had each. */
function Checks({
	practice: { practiceSlug, practiceName, status, checks, reason },
	links: { outcomeLink, problemsLink },
}: {
	practice: PlannedPractice;
	links: ListLinks;
}) {
	const counts = checks === null ? [] : outcomeCounts({ checks });
	if (counts.length === 0) {
		if (status === "DONE") {
			if (checks === null) {
				return "Private";
			}
			// The reason says why there is none, or that nobody knows whether there was one.
			return reason === null ? "No check" : null;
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
