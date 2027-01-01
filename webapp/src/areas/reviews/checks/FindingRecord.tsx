import { CircleCheckIcon, SparklesIcon, Undo2Icon } from "lucide-react";
import type { ReactNode } from "react";

import {
	definitionFor,
	type StatusDef,
	type StatusDefs,
} from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { InlineLink } from "@/components/ui/inline-link";
import { SEVERITY_DEFS, type Severity } from "@/domain/reviews/severity-defs";

import { type Responsible, ResponsiblePeople } from "./SubjectChecks";

const STRENGTH_DEF: StatusDef = {
	label: "Strength",
	icon: SparklesIcon,
	badgeVariant: "success",
	description: "Something in this work that is done well, with the place that shows it.",
};

/** A Finding has three levels of severity. */
export type FindingSeverity = Exclude<Severity, "TRIVIAL">;

export type FindingKind = { kind: "POSITIVE" } | { kind: "NEGATIVE"; severity: FindingSeverity };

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

/** One answer that a Finding explains, in the words of its question. */
export interface ExplainedAnswer {
	question: string;
	answer: string;
	/** Where the Check stands on the page, while it is in sight. */
	href?: string;
}

export type FindingRecordProps = FindingKind & {
	state?: FindingState;
	/** What Hephaestus concluded, in one sentence. */
	claim: string;
	/** Whose part of the work it is about, where the Checks that it explains name the same people. */
	responsible?: Responsible;
	/** Where the work shows it: the quoted places (`WorkEvidenceList`). A strength has them as a problem does. */
	evidence: ReactNode;
	/** Why it matters here, in the words of the Finding. */
	explanation?: string;
	/** The answers that this Finding explains. None is possible: Hephaestus can notice a thing while it reads. */
	answers: readonly ExplainedAnswer[];
	/** What the claim rests on: a practice, a cited passage or a requirement of the work itself. */
	basis?: ReactNode;
	/** Where the reader can learn about it, where that is not the basis itself. */
	learning?: ReactNode;
	/** The one quiet action of the reader, beside the kind (`DisputeRecord`). */
	action?: ReactNode;
	/** What was said against the Finding, and the form while the reader writes (`DisputeRecord`). */
	dispute?: ReactNode;
	/** Where a Check leads to the Finding. */
	id?: string;
	/** The id of the heading, for an action that the claim describes. */
	headingId?: string;
	/** One step below the heading that the Finding stands under. */
	headingLevel?: 3 | 4 | 5;
};

/**
 * One conclusion that the evidence supports, a strength or a problem: what it is, where the work
 * shows it, and why it matters. What to do next is no part of a Finding. The feedback says it.
 */
export function FindingRecord({
	state = "ACTIVE",
	claim,
	responsible,
	evidence,
	explanation,
	answers,
	basis,
	learning,
	action,
	dispute,
	id,
	headingId,
	headingLevel = 4,
	...finding
}: FindingRecordProps) {
	const Heading = `h${headingLevel}` as const;
	const [only, ...more] = answers;
	return (
		<article
			id={id}
			className="flex min-w-0 scroll-mt-4 flex-col gap-3 rounded-xl border bg-card p-4"
		>
			<div className="flex flex-wrap items-center justify-between gap-x-3 gap-y-1">
				<div className="flex flex-wrap items-center gap-x-2 gap-y-1">
					<StatusBadge
						def={
							finding.kind === "POSITIVE"
								? STRENGTH_DEF
								: definitionFor(SEVERITY_DEFS, finding.severity)
						}
					/>
					{finding.kind === "NEGATIVE" && (
						<span className="text-xs text-muted-foreground">Problem</span>
					)}
					{state !== "ACTIVE" && <StatusBadge def={definitionFor(ENDED_DEFS, state)} />}
				</div>
				{action}
			</div>
			{state !== "ACTIVE" && (
				<p className="text-xs text-muted-foreground">
					{definitionFor(ENDED_DEFS, state).description}
				</p>
			)}
			<Heading id={headingId} className="font-medium wrap-anywhere">
				{claim}
			</Heading>
			{responsible !== undefined && <ResponsiblePeople {...responsible} />}
			{evidence}
			{explanation !== undefined && <p className="text-sm wrap-anywhere">{explanation}</p>}
			<div className="flex flex-col gap-1 text-xs wrap-anywhere text-muted-foreground">
				{/* A Finding that ended names no Check any more, whether or not it came from one. */}
				{only === undefined && state === "ACTIVE" && (
					<p>
						Not from a Check: Hephaestus noticed this while it read the work. It counts in no
						standing.
					</p>
				)}
				{only !== undefined && more.length === 0 && (
					<p>
						Explains the answer <Explained {...only} />
					</p>
				)}
				{more.length > 0 && (
					<>
						<p>Explains {answers.length} answers:</p>
						<ul className="flex list-disc flex-col gap-1 ps-4">
							{answers.map((answer, index) => (
								// A question can stand under two subjects, so only the place tells two answers apart.
								<li key={index}>
									<Explained {...answer} />
								</li>
							))}
						</ul>
					</>
				)}
				{(basis !== undefined || learning !== undefined) && (
					<p>
						{basis !== undefined && <>Based on {basis}. </>}
						{learning !== undefined && <>Learn more in {learning}.</>}
					</p>
				)}
			</div>
			{dispute}
		</article>
	);
}

/** "“Unclear” to Does the comment say what to change?", with the way to the Check where it is in sight. */
function Explained({ question, answer, href }: ExplainedAnswer) {
	return (
		<>
			“{answer}” to <InlineLink href={href}>{question}</InlineLink>
		</>
	);
}
