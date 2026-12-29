import type { ReactNode } from "react";
import type { ResultDetail } from "@/api/types.gen";
import { toEvidenceLocations } from "@/areas/reviews/profile/evidence";
import { EvidenceFileBlock } from "@/areas/reviews/profile/EvidenceFileBlock";
import { Section } from "@/components/patterns/page/Section";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { FEEDBACK_RESOLUTION_DEFS } from "@/components/practice-vocabulary/feedback-resolution-defs";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { exposedFeedback } from "@/components/practice-vocabulary/own-delivery-state-defs";
import { formatDateTime } from "@/lib/dates";
import { hasText } from "@/lib/text";

interface PracticeReviewPairProps {
	first: ResultDetail;
	second: ResultDetail;
	openReview: (result: ResultDetail) => ReactNode;
}

function exactPassages(result: ResultDetail) {
	const citations = result.evidence?.citations ?? [];
	return toEvidenceLocations(
		citations.filter(
			({ quote, verification }) => hasText(quote) && verification?.status === "VERIFIED",
		),
	);
}

function changedPassage(first: ResultDetail, second: ResultDetail) {
	const left = exactPassages(first);
	const right = exactPassages(second);
	const before = left[0];
	const after = right[0];
	if (left.length !== 1 || right.length !== 1 || before === undefined || after === undefined) {
		return;
	}
	if (
		before.sourceKind !== after.sourceKind ||
		!hasText(before.path) ||
		before.path !== after.path ||
		before.startLine === undefined ||
		before.startLine !== after.startLine ||
		before.endLine !== after.endLine ||
		before.side !== after.side ||
		!hasText(before.snippet) ||
		!hasText(after.snippet) ||
		before.snippet === after.snippet
	) {
		return;
	}
	return { ...after, change: { before: before.snippet, after: after.snippet }, snippet: undefined };
}

function ReviewExcerpt({
	result,
	openReview,
	showPassage,
}: {
	result: ResultDetail;
	openReview: PracticeReviewPairProps["openReview"];
	showPassage: boolean;
}) {
	const passages = exactPassages(result);
	const feedback = exposedFeedback(result.feedback);
	return (
		<div className="min-w-0 space-y-3 rounded-lg border p-4">
			<div className="flex flex-wrap items-center justify-between gap-2">
				<p className="text-sm font-medium">
					{result.item.label} {result.item.title}
				</p>
				<StatusBadge def={definitionFor(OUTCOME_DEFS, result.outcome)} />
			</div>
			<p className="text-xs text-muted-foreground">
				{formatDateTime(result.capturedAt ?? result.recordedAt)} ·{" "}
				{result.practiceVersionNumber === null
					? "Practice version unavailable"
					: `Practice version ${result.practiceVersionNumber}`}
			</p>
			{showPassage &&
				(passages.length > 0 ? (
					passages.map((location, index) => (
						<EvidenceFileBlock
							key={`${location.path ?? location.sourceKind}-${index}`}
							location={location}
						/>
					))
				) : (
					<p className="text-sm text-muted-foreground">No verified passage to show.</p>
				))}
			{hasText(result.summary) && <p className="text-sm">{result.summary}</p>}
			{hasText(result.notRead) && <p className="text-sm text-muted-foreground">{result.notRead}</p>}
			{feedback.map(({ id, deliveredAt, response }) => (
				<div key={id} className="space-y-1 text-sm">
					{deliveredAt !== undefined && <p>Feedback · {formatDateTime(deliveredAt)}</p>}
					{response?.createdAt !== undefined && (
						<p>
							Your answer · {formatDateTime(response.createdAt)}
							{hasText(response.resolution) &&
								` · ${definitionFor(FEEDBACK_RESOLUTION_DEFS, response.resolution).label}`}
						</p>
					)}
					{hasText(response?.comment) && <p>{response.comment}</p>}
				</div>
			))}
			{openReview(result)}
		</div>
	);
}

export function PracticeReviewPair({
	first: left,
	second: right,
	openReview,
}: PracticeReviewPairProps) {
	const [first, second] =
		left.recordedAt <= right.recordedAt ? ([left, right] as const) : ([right, left] as const);
	const sameWork = first.item.id === second.item.id;
	const comparable =
		first.practiceVersionId !== null &&
		first.practiceVersionId === second.practiceVersionId &&
		first.practiceSlug === second.practiceSlug &&
		first.markedIncorrectAt === null &&
		second.markedIncorrectAt === null;
	if (!comparable) {
		return (
			<Section
				level={3}
				title="Cannot compare these reviews"
				description="The reviews need the same known criteria and results that have not been marked incorrect."
			>
				<div className="flex flex-wrap gap-4">
					{openReview(first)}
					{openReview(second)}
				</div>
			</Section>
		);
	}
	const change = sameWork ? changedPassage(first, second) : undefined;
	return (
		<Section level={3} title={sameWork ? "Same work" : "Different work"}>
			<div className="grid min-w-0 gap-4 sm:grid-cols-2">
				<ReviewExcerpt result={first} openReview={openReview} showPassage={change === undefined} />
				<ReviewExcerpt result={second} openReview={openReview} showPassage={change === undefined} />
			</div>
			{change && <EvidenceFileBlock location={change} />}
		</Section>
	);
}
