import { ArrowRightIcon } from "lucide-react";
import type { ReactElement } from "react";
import { definitionFor, UNKNOWN_STATUS_DEF } from "@/components/patterns/status/status-def";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { Sentence } from "@/integrations/items/sentence";

import type { ItemRef, ReviewDetail, ReviewLineage } from "@/api/types.gen";
import { claimCurrentnessNote } from "@/components/practice-vocabulary/claim-currentness";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { SEVERITY_DEFS } from "@/components/practice-vocabulary/severity-defs";
import { useNow } from "@/hooks/use-now";
import { feedbackLocationSentence } from "@/integrations/items/feedback-location-defs";
import { ItemReference } from "@/integrations/items/ItemReference";
import { formatDayTime } from "@/lib/dates";
import { hasText, countOf } from "@/lib/text";

import {
	feedbackLocation,
	gapLabel,
	isSlowGap,
	type LineageFeedback,
	type LineageRecords,
	lineageRecords,
	type NumberedResult,
	stageCounts,
} from "./lineage-chain";
import { sameTraceNode, type TraceNode } from "./review-trace";
import { feedbackLoss, traceReview } from "./trace-bottleneck";
import { traceVerdict } from "./trace-verdict";

export interface TraceStepFactsProps {
	lineage: ReviewLineage;
	/** The step whose facts these are. */
	node: TraceNode;
	numbered: readonly NumberedResult[];
	/** The record the trace was opened for, whose verdict already heads the trace. */
	here?: TraceNode;
	review?: ReviewDetail;
	/**
	 * Whether every step shows its facts, as "Expand all" asks. The checks' table then names
	 * each practice, so a piece of feedback does not name them again.
	 */
	everyStep?: boolean;
}

export function traceStepFacts(props: TraceStepFactsProps): ReactElement | null {
	const { node, lineage, numbered, here, review, everyStep = false } = props;
	const records = lineageRecords(lineage);
	// The record the trace stands on already heads it with its verdict.
	const told = sameTraceNode(here, node);
	switch (node.kind) {
		case "end":
		case "checks": {
			return null;
		}
		case "work": {
			return records.item === undefined ? null : <ItemFacts item={records.item} />;
		}
		case "review": {
			return <ReviewFacts records={records} detail={review} />;
		}
		case "check": {
			const entry = numbered.find((candidate) => candidate.check.id === node.id);
			return entry === undefined ? null : (
				<ResultFacts lineage={lineage} entry={entry} told={told} />
			);
		}
		case "feedback": {
			const feedback = records.feedback.find((candidate) => candidate.id === node.id);
			return feedback === undefined ? null : (
				<FeedbackFacts
					feedback={feedback}
					lineage={lineage}
					item={records.item}
					numbered={numbered}
					told={told}
					namesSources={!everyStep}
				/>
			);
		}
	}
}

function ResultFacts({
	lineage,
	entry,
	told,
}: {
	lineage: ReviewLineage;
	entry: NumberedResult;
	told: boolean;
}) {
	const { check } = entry;
	const node: TraceNode = { kind: "check", id: check.id };
	const currentness = claimCurrentnessNote(check);
	return (
		<DescriptionList variant="compact" size="sm">
			{!told && (
				<DescriptionListRow label="Outcome">
					{traceVerdict(lineage, node).sentence}
				</DescriptionListRow>
			)}
			<DescriptionListRow label="Recorded">
				<DayTime at={check.recordedAt} />
			</DescriptionListRow>
			{currentness !== undefined && (
				<DescriptionListRow label="Current">{currentness}</DescriptionListRow>
			)}
		</DescriptionList>
	);
}

function DayTime({ at, from }: { at: Date; from?: Date | null }) {
	const today = new Date(useNow());
	const slow = from != null && isSlowGap((at.getTime() - from.getTime()) / 1000);
	return (
		<span className="inline-flex flex-wrap items-baseline gap-x-1.5">
			<time dateTime={at.toISOString()} className="tabular-nums">
				{formatDayTime(at, today)}
			</time>
			{from != null && from.getTime() <= at.getTime() && (
				<span
					className={
						slow
							? "text-xs font-medium text-warning tabular-nums"
							: "text-xs text-muted-foreground tabular-nums"
					}
				>
					{gapLabel(from, at)}
				</span>
			)}
		</span>
	);
}

function ItemFacts({ item }: { item: ItemRef }) {
	return (
		<DescriptionList variant="compact" size="sm">
			<DescriptionListRow label="Work">
				<ItemReference to={item.reference} level="rich" />
			</DescriptionListRow>
			{item.removedAt !== undefined && (
				<DescriptionListRow label="Removed">
					<DayTime at={item.removedAt} />
				</DescriptionListRow>
			)}
		</DescriptionList>
	);
}

function StageLine({ records }: { records: LineageRecords }) {
	const counts = stageCounts(records);
	const stages = [
		countOf(counts.checks, "listed check", "listed checks"),
		countOf(counts.feedback, "listed piece of feedback", "listed pieces of feedback"),
		`${counts.reached} reached the developer`,
	];
	return (
		<span className="flex flex-wrap items-center gap-1">
			{stages.map((stage, index) => (
				<span key={stage} className="inline-flex items-center gap-1">
					{index > 0 && <ArrowRightIcon aria-hidden className="size-3 text-muted-foreground" />}
					{stage}
				</span>
			))}
		</span>
	);
}

function ReviewFacts({
	records,
	detail,
}: {
	records: LineageRecords;
	detail: ReviewDetail | undefined;
}) {
	const review = traceReview(records, detail);
	if (review === undefined) {
		return null;
	}
	const pickedUp = detail?.firstStartedAt ?? undefined;
	return (
		<DescriptionList variant="compact" size="sm">
			<DescriptionListRow label="Asked for">
				<DayTime at={review.createdAt} />
			</DescriptionListRow>
			{pickedUp !== undefined && (
				<DescriptionListRow label="Picked up">
					<DayTime at={pickedUp} from={review.createdAt} />
				</DescriptionListRow>
			)}
			{review.completedAt !== undefined && (
				<DescriptionListRow label="Finished">
					<DayTime at={review.completedAt} from={pickedUp ?? review.createdAt} />
				</DescriptionListRow>
			)}
			{hasText(detail?.model) && (
				<DescriptionListRow label="Model">{detail.model}</DescriptionListRow>
			)}
			<DescriptionListRow label="How far">
				<StageLine records={records} />
			</DescriptionListRow>
		</DescriptionList>
	);
}

/**
 * What became of a piece, said without the trace's opening words: why it was lost where it was,
 * otherwise where its path ended.
 */
function outcomeText(feedback: LineageFeedback, lineage: ReviewLineage): string {
	const loss = feedbackLoss(feedback);
	if (loss !== undefined) {
		return loss.text;
	}
	const { end } = traceVerdict(lineage, { kind: "feedback", id: feedback.id });
	return `${end.label}: ${end.reason}.`;
}

function FeedbackFacts({
	feedback,
	lineage,
	item,
	numbered,
	told,
	namesSources,
}: {
	feedback: LineageFeedback;
	lineage: ReviewLineage;
	item: ItemRef | undefined;
	numbered: readonly NumberedResult[];
	told: boolean;
	namesSources: boolean;
}) {
	const location = feedbackLocation(feedback, item);
	const sources = numbered.filter(({ check }) => feedback.basis.includes(check.id));
	return (
		<DescriptionList variant="compact" size="sm">
			<DescriptionListRow label="Destination">
				{location === undefined ? (
					UNKNOWN_STATUS_DEF.label
				) : (
					<Sentence parts={feedbackLocationSentence(location, item ?? null)} interactive={false} />
				)}
			</DescriptionListRow>
			{!told && (
				<DescriptionListRow label="Outcome">{outcomeText(feedback, lineage)}</DescriptionListRow>
			)}
			{feedback.deliveredAt !== null && (
				<DescriptionListRow label="Delivered">
					<DayTime at={feedback.deliveredAt} />
				</DescriptionListRow>
			)}
			{namesSources && sources.length > 0 && (
				<DescriptionListRow label="Written from">
					<ul className="space-y-0.5">
						{sources.map(({ check, number }) => (
							<li key={check.id}>
								<span className="text-muted-foreground tabular-nums">{number}</span>{" "}
								{check.practiceName}
								<span className="text-muted-foreground">
									{` · ${definitionFor(OUTCOME_DEFS, check.outcome).label.toLowerCase()}${
										check.severity === null
											? ""
											: `, ${definitionFor(SEVERITY_DEFS, check.severity).label.toLowerCase()}`
									}`}
								</span>
							</li>
						))}
					</ul>
				</DescriptionListRow>
			)}
		</DescriptionList>
	);
}
