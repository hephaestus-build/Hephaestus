import type { ReactNode } from "react";

import type { Problem, ResultDetail, ItemRef } from "@/api/types.gen";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { currentnessCopy } from "@/components/practice-vocabulary/claim-currentness";
import { NotReadNote } from "@/components/practice-vocabulary/NotReadNote";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { ReviewedPassages } from "@/integrations/citations/ResultEvidence";
import { refKey } from "@/integrations/items/ladder";
import { asDate, formatDate, formatTime } from "@/lib/dates";
import { isAvailableReference } from "@/lib/item-reference";
import { hasText } from "@/lib/text";

export interface ProblemFollowUpProps {
	earlier: ResultDetail;
	problem: Problem;
	link: ResultDetail["followUps"][number];
	later: ResultDetail;
	open: ReactNode;
}

function recorded(result: ResultDetail) {
	return (
		<span className="inline-flex min-w-0 flex-wrap items-center gap-2 text-sm">
			<time title={formatTime(result.recordedAt)} dateTime={result.recordedAt.toISOString()}>
				{formatDate(result.recordedAt)}
			</time>
			<StatusBadge def={definitionFor(OUTCOME_DEFS, result.outcome)} />
			{hasText(result.reviewedHead) && (
				<code title={result.reviewedHead} className="text-xs">
					{result.reviewedHead.slice(0, 8)}
				</code>
			)}
		</span>
	);
}

function sameWork(first: ItemRef, second: ItemRef) {
	return (
		first.id === second.id &&
		first.kind === second.kind &&
		first.removedAt == null &&
		second.removedAt == null &&
		isAvailableReference(first.reference) &&
		isAvailableReference(second.reference) &&
		refKey(first.reference) === refKey(second.reference)
	);
}

function oneQuote(citations: Problem["citations"] | undefined) {
	return citations?.length === 1 && hasText(citations[0]?.quote);
}

const comparisonText = {
	ABSENT: "This review did not report the same problem.",
	UNCHANGED: "This review reported the same problem.",
	UPDATED: "This review reported the problem with different details.",
};

/** A comparison says whether this problem recurred. The later observation alone supplies its outcome. */
export function ProblemFollowUp({ earlier, problem, link, later, open }: ProblemFollowUpProps) {
	const priorTime = asDate(earlier.recordedAt);
	const nextTime = asDate(later.recordedAt);
	if (
		problem.resultId !== earlier.id ||
		problem.id !== link.priorProblemId ||
		later.id !== link.resultId ||
		earlier.id === later.id ||
		earlier.practiceSlug !== later.practiceSlug ||
		!sameWork(earlier.item, later.item) ||
		!priorTime ||
		!nextTime ||
		nextTime <= priorTime ||
		nextTime.getTime() !== asDate(link.recordedAt)?.getTime() ||
		!hasText(earlier.itemVersion) ||
		!hasText(later.itemVersion) ||
		later.itemVersion !== link.itemVersion ||
		(link.reviewedHead ?? null) !== (later.reviewedHead ?? null) ||
		earlier.markedIncorrectAt != null ||
		later.markedIncorrectAt != null
	) {
		return null;
	}
	const nextProblem = later.problems.find(
		(entry) => entry.id === link.problemId && entry.resultId === later.id,
	);
	const { comparison } = link;
	if (comparison !== "ABSENT" && comparison !== "UPDATED" && comparison !== "UNCHANGED") {
		return null;
	}
	if (comparison === "ABSENT" ? link.problemId != null : !nextProblem) {
		return null;
	}
	const summary = nextProblem?.summary ?? later.summary;
	const note = currentnessCopy(later)?.note;
	// A result-wide citation has no problem id. Only offer the two review passages
	// when the original had one problem and the later observation met the practice.
	const citations =
		nextProblem?.citations ??
		(earlier.problems.length === 1 && later.outcome === "MET"
			? later.evidence?.citations
			: undefined);
	const compare = oneQuote(problem.citations) && oneQuote(citations);
	return (
		<div className="min-w-0 space-y-2 border-s-2 ps-3 text-sm wrap-anywhere">
			<div className="flex flex-wrap items-center gap-x-3 gap-y-1">
				{recorded(later)}
				{open}
			</div>
			{hasText(note) && <p>{note}</p>}
			<NotReadNote notRead={later.notRead} />
			<p>{comparisonText[comparison]}</p>
			{compare && (
				<ReviewedPassages
					item={earlier.item.reference}
					earlier={{
						request: {
							resultId: earlier.id,
							locator: { piece: "PROBLEM", problemId: problem.id, index: 0 },
						},
						version: earlier.itemVersion,
						label: recorded(earlier),
					}}
					later={{
						request: {
							resultId: later.id,
							locator: nextProblem
								? { piece: "PROBLEM", problemId: nextProblem.id, index: 0 }
								: { piece: "CITATION", index: 0 },
						},
						version: later.itemVersion,
						label: recorded(later),
					}}
				/>
			)}
			{hasText(summary) && <p>{summary}</p>}
		</div>
	);
}
