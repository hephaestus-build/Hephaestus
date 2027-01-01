import { CircleCheckIcon, SparklesIcon, Undo2Icon } from "lucide-react";
import type { ReactNode } from "react";

import {
	definitionFor,
	type StatusDef,
	type StatusDefs,
} from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { SEVERITY_DEFS, type Severity } from "@/components/practice-vocabulary/severity-defs";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";

import { countOf } from "./check-answer";

const STRENGTH_DEF: StatusDef = {
	label: "Strength",
	icon: SparklesIcon,
	badgeVariant: "success",
	description: "Something in this work that is done well, with the place that shows it.",
};

/** A Finding has three levels of severity. */
export type FindingSeverity = Exclude<Severity, "TRIVIAL">;

export type FindingKind = { kind: "STRENGTH" } | { kind: "PROBLEM"; severity: FindingSeverity };

/** A Finding that is no longer active says so. An active one says nothing. */
export type FindingState = "ACTIVE" | "RESOLVED" | "WITHDRAWN";

const ENDED_DEFS: StatusDefs<Exclude<FindingState, "ACTIVE">> = {
	RESOLVED: {
		label: "Resolved",
		icon: CircleCheckIcon,
		badgeVariant: "outline",
		description: "A later version of the work no longer shows this.",
	},
	WITHDRAWN: {
		label: "Withdrawn",
		icon: Undo2Icon,
		badgeVariant: "outline",
		description: "Hephaestus took this Finding back. It no longer counts.",
	},
};

export type FindingRecordProps = FindingKind & {
	state?: FindingState;
	/** What Hephaestus concluded, in one sentence. */
	claim: string;
	/** What the claim rests on: a practice, a cited passage or a requirement of the work itself. */
	basis: ReactNode;
	/** How many Checks this Finding explains. None is possible: Hephaestus can notice a thing while it reads. */
	checks: number;
	/** How many places the evidence quotes. */
	quotes: number;
	/** The quoted evidence. A strength opens it as a problem does. */
	evidence: ReactNode;
	evidenceOpen?: boolean;
	/** The reader's say on the Finding (`Disagreement`). */
	disagreement?: ReactNode;
	/** One step below the heading that the Finding stands under. */
	headingLevel?: 3 | 4 | 5;
};

/**
 * One conclusion that the evidence supports: a strength or a problem, each with its evidence. What to
 * do next is no part of a Finding. The feedback says it.
 */
export function FindingRecord({
	state = "ACTIVE",
	claim,
	basis,
	checks,
	quotes,
	evidence,
	evidenceOpen = false,
	disagreement,
	headingLevel = 4,
	...finding
}: FindingRecordProps) {
	const Heading = `h${headingLevel}` as const;
	return (
		<article className="flex min-w-0 flex-col gap-2 rounded-lg border p-3">
			<div className="flex flex-wrap items-center gap-x-2 gap-y-1">
				<StatusBadge
					def={
						finding.kind === "STRENGTH"
							? STRENGTH_DEF
							: definitionFor(SEVERITY_DEFS, finding.severity)
					}
				/>
				{finding.kind === "PROBLEM" && (
					<span className="text-xs text-muted-foreground">Problem</span>
				)}
				{state !== "ACTIVE" && <StatusBadge def={definitionFor(ENDED_DEFS, state)} />}
			</div>
			{state !== "ACTIVE" && (
				<p className="text-xs text-muted-foreground">
					{definitionFor(ENDED_DEFS, state).description}
				</p>
			)}
			<Heading className="text-sm font-medium wrap-anywhere">{claim}</Heading>
			<p className="text-xs text-muted-foreground">
				{checks === 0
					? "Not from a Check: Hephaestus noticed this while it read the work."
					: `Explains ${countOf(checks, { one: "Check", many: "Checks" })}.`}{" "}
				Based on {basis}.
			</p>
			<Collapsible defaultOpen={evidenceOpen}>
				<CollapsibleSummary>
					{quotes === 0
						? "Evidence"
						: `Evidence: ${countOf(quotes, { one: "quote", many: "quotes" })}`}
				</CollapsibleSummary>
				<CollapsibleContent>
					<div className="pt-2">{evidence}</div>
				</CollapsibleContent>
			</Collapsible>
			{disagreement}
		</article>
	);
}
