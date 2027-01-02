import { getOwnCheckOptions } from "@/api/@tanstack/react-query.gen";
import type { VisibleReference, WorkCheck } from "@/api/types.gen";
import { ProblemList } from "@/areas/reviews/findings/ProblemList";
import { additionalEvidence, CitationEvidence } from "@/domain/evidence/CitationEvidence";
import { refKey } from "@/domain/items/item-reference";
import { claimCurrentnessNote } from "@/domain/learning/claim-currentness";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import { hasText } from "@/lib/text";
import { useEvidenceRead } from "@/runtime/tanstack-query/use-evidence-read";

/** The evidence of one of the reader's own checks, on the work that it is about. */
export function ItemCheckContainer({
	workspaceSlug,
	reviewId,
	itemId,
	reference,
	result,
}: {
	workspaceSlug: string;
	reviewId: string;
	itemId: string;
	reference: VisibleReference;
	result: WorkCheck;
}) {
	const read = useEvidenceRead(
		getOwnCheckOptions({ path: { workspaceSlug, checkId: result.checkId } }),
	);
	const record = read.status === "ready" ? read.data : undefined;
	const explanation = hasText(result.explanation) && (
		<p className="wrap-anywhere whitespace-pre-wrap">{result.explanation}</p>
	);
	if (
		!record ||
		record.id !== result.checkId ||
		record.reviewId !== reviewId ||
		record.outcome !== result.outcome ||
		record.item.id !== itemId ||
		!isAvailableReference(record.item.reference) ||
		refKey(record.item.reference) !== refKey(reference)
	) {
		return explanation;
	}
	let note = claimCurrentnessNote(record);
	if (record.currentness === "STALE") {
		note = "This check is out of date.";
	}
	const problems = record.problems.filter((problem) => problem.checkId === result.checkId);
	const { explanationAt, ...passages } = additionalEvidence(
		record.evidence?.citations ?? [],
		problems,
	);
	return (
		<div className="grid min-w-0 gap-2 wrap-anywhere">
			{explanationAt === undefined && explanation}
			{hasText(note) && <p className="text-xs text-muted-foreground">{note}</p>}
			{problems.length > 0 && (
				<ProblemList
					problems={problems}
					numbered={problems.length > 1}
					originalSuggestion={record.currentness !== "CURRENT" || record.markedIncorrectAt != null}
					evidence={(problem, suggestion) => (
						<CitationEvidence
							reference={reference}
							checkId={result.checkId}
							problemId={problem.id}
							citations={problem.citations}
						>
							{explanationAt === "problem" &&
								result.explanation !== problem.explanation &&
								explanation}
							{suggestion}
						</CitationEvidence>
					)}
				/>
			)}
			<CitationEvidence reference={reference} checkId={result.checkId} {...passages}>
				{explanationAt === "check" && explanation}
			</CitationEvidence>
		</div>
	);
}
