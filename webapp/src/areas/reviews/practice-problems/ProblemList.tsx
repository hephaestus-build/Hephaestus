import { FootprintsIcon } from "lucide-react";
import { definitionFor } from "@/components/patterns/status/status-def";

import { cn } from "cn";
import type { ReactNode } from "react";

import type { Problem, ProblemSummary } from "@/api/types.gen";
import {
	UNTRUSTED_MARKDOWN_PROSE,
	UntrustedMarkdown,
} from "@/components/patterns/content/UntrustedMarkdown";
import type { DetailStackEntry } from "@/components/patterns/details/drawer/detail-stack";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { SEVERITY_DEFS } from "@/components/practice-vocabulary/severity-defs";
import { hasText } from "@/lib/text";

/** A problem in full, or as a list read sends it: its severity and summary only. */
export type ProblemEntry = Problem | ProblemSummary;

export interface ProblemCardProps {
	problem: ProblemEntry;
	/**
	 * The passages that show the problem, drawn for the reader: the operator's evidence view or the
	 * developer's. Each surface keeps its own access rules, so the card only places what it is given.
	 */
	evidence?: (problem: Problem, note: ReactNode) => ReactNode;
	/**
	 * The level that shows this problem on its own. It takes the place of the level the card is on,
	 * which is a step in history, so Back returns there.
	 */
	open?: DetailStackEntry;
	/** Its place in the list, shown in a small circle before the summary where the list numbers them. */
	number?: number;
	/** Advice from an outdated or disputed review stays in the record. */
	originalSuggestion?: boolean;
}

/** One problem under a Not met result: its severity, summary, evidence, explanation and suggestion. */
export function ProblemCard({
	problem,
	evidence,
	open,
	number,
	originalSuggestion = false,
}: ProblemCardProps) {
	const full = "citations" in problem ? problem : undefined;
	const summary = problem.summary.trim();
	const note = (hasText(full?.explanation) || hasText(full?.nextStep)) && (
		<div className="space-y-3">
			{hasText(full.explanation) && <ProblemProse>{full.explanation}</ProblemProse>}
			{hasText(full.nextStep) && (
				<div className="space-y-1 rounded-lg bg-muted/50 p-3 text-sm">
					{/* The feedback card's sign for what to do next, so a next step reads the same everywhere. */}
					<p className="flex items-center gap-1.5 font-semibold">
						<FootprintsIcon aria-hidden className="size-3.5 shrink-0" />
						{originalSuggestion ? "Original suggestion" : "Next step"}
					</p>
					<ProblemProse>{full.nextStep}</ProblemProse>
				</div>
			)}
		</div>
	);
	return (
		<div className="flex min-w-0 flex-col gap-3">
			<div className="flex flex-wrap items-baseline gap-2">
				{number !== undefined && (
					// The list is an `ol`, so a screen reader counts it already. The number leads in its
					// circle, then the severity, then the summary: "1 Major The caching change hides…".
					<span
						aria-hidden
						data-problem-number=""
						className="flex size-5 shrink-0 items-center justify-center rounded-full bg-muted text-xs font-semibold text-foreground tabular-nums"
					>
						{number}
					</span>
				)}
				{/* The severity, from the same registry on every surface: the operator ranks problems by it,
				    and the developer reads which problem blocks the work and which is a small gap. */}
				<StatusBadge def={definitionFor(SEVERITY_DEFS, problem.severity)} />
				<p className="min-w-0 flex-1 basis-48 text-sm font-semibold text-pretty wrap-anywhere">
					{open === undefined ? (
						summary
					) : (
						<DetailStackLink entry={open} single className="underline-offset-4 hover:underline">
							{summary}
						</DetailStackLink>
					)}
				</p>
			</div>
			{full && evidence ? evidence(full, note) : note}
		</div>
	);
}

// The review writes a problem's explanation and next step in Markdown.
function ProblemProse({ children }: { children: string }) {
	return (
		<div className={cn(UNTRUSTED_MARKDOWN_PROSE, "text-sm text-pretty text-foreground")}>
			<UntrustedMarkdown>{children}</UntrustedMarkdown>
		</div>
	);
}

export interface ProblemListProps {
	problems: readonly ProblemEntry[];
	/** The evidence of one problem in full; a summary has none. */
	evidence?: ProblemCardProps["evidence"];
	/** Later observations about this problem, after its original suggestion. */
	followUp?: (problem: Problem) => ReactNode;
	/** The level of one problem, where the surface can open it. */
	open?: (problemId: string) => DetailStackEntry;
	/** Numbers the problems 1, 2, each in a small circle, in the order shown. */
	numbered?: boolean;
	/** The result is no longer current or an admin marked it incorrect. */
	originalSuggestion?: boolean;
}

function positionOf(problem: ProblemEntry): number {
	return "position" in problem ? problem.position : 0;
}

/** A result's problems in the order the review recorded them. */
export function ProblemList({
	problems,
	followUp,
	evidence,
	open,
	numbered = false,
	originalSuggestion = false,
}: ProblemListProps) {
	// A summary carries no position; the list read sends summaries in the recorded order already.
	const ordered = [...problems].sort((a, b) => positionOf(a) - positionOf(b));
	return (
		<ol aria-label="Problems" className="min-w-0 divide-y">
			{ordered.map((problem, index) => (
				<li key={problem.id} className="min-w-0 space-y-3 py-5 first:pt-0 last:pb-0">
					<ProblemCard
						problem={problem}
						evidence={evidence}
						open={open?.(problem.id)}
						number={numbered ? index + 1 : undefined}
						originalSuggestion={originalSuggestion}
					/>
					{"citations" in problem && followUp?.(problem)}
				</li>
			))}
		</ol>
	);
}
