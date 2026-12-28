import { ArrowRightIcon } from "lucide-react";
import type { ReactElement } from "react";
import { definitionFor, UNKNOWN_STATUS_DEF } from "@/components/patterns/status/status-def";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";

import type { ItemRef, ReviewDetail, ReviewLineage } from "@/api/types.gen";
import { feedbackLocationSentence } from "@/areas/reviews/vocabulary/feedback-location-defs";
import { claimCurrentnessNote } from "@/components/practice-vocabulary/claim-currentness";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { SEVERITY_DEFS } from "@/components/practice-vocabulary/severity-defs";
import { InlineLink } from "@/components/ui/inline-link";
import { useNow } from "@/hooks/use-now";
import { formatDayTime } from "@/lib/dates";
import { hasText } from "@/lib/text";

import { firstStartedAt, latestAttempt } from "./job-utils";
import {
	countOf,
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
	 * Whether every step shows its facts, as "Expand all" asks. The results' table then names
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
		case "results": {
			return null;
		}
		case "work": {
			return records.item === undefined ? null : <ItemFacts item={records.item} />;
		}
		case "review": {
			return <ReviewFacts records={records} detail={review} />;
		}
		case "result": {
			const entry = numbered.find((candidate) => candidate.result.id === node.id);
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
	const { result } = entry;
	const node: TraceNode = { kind: "result", id: result.id };
	const currentness = claimCurrentnessNote(result);
	return (
		<DescriptionList variant="compact" size="sm">
			{!told && (
				<DescriptionListRow label="Outcome">
					{traceVerdict(lineage, node).sentence}
				</DescriptionListRow>
			)}
			<DescriptionListRow label="Recorded">
				<DayTime at={result.recordedAt} />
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

export const PROVIDER_NAMES = {
	GITHUB: "GitHub",
	GITLAB: "GitLab",
	SLACK: "Slack",
	OUTLINE: "Outline",
	FIGMA: "Figma",
} satisfies Record<string, string>;

function ItemFacts({ item }: { item: ItemRef }) {
	if (!hasText(item.url) && item.removedAt === undefined) {
		return null;
	}
	return (
		<DescriptionList variant="compact" size="sm">
			{hasText(item.url) && (
				<DescriptionListRow label="Link">
					<InlineLink external href={item.url} tone="prose">
						{`Open on ${item.provider === undefined ? "its site" : definitionFor(PROVIDER_NAMES, item.provider, "its site")}`}
					</InlineLink>
				</DescriptionListRow>
			)}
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
		countOf(counts.results, "listed result", "listed results"),
		countOf(counts.feedback, "listed piece of feedback", "listed pieces of feedback"),
		`${counts.reached} delivered in full or in part`,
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
	const jobs = detail?.runtime?.jobs ?? [];
	// Without the first pickup, Finished counts from the request rather than from a later attempt.
	const pickedUp = firstStartedAt(detail?.runtime);
	const latest = latestAttempt(jobs);
	return (
		<DescriptionList variant="compact" size="sm">
			<DescriptionListRow label="Review created">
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
			{latest !== undefined && (
				<DescriptionListRow label="Latest attempt">{latest}</DescriptionListRow>
			)}
			{hasText(detail?.model) && (
				<DescriptionListRow label="Model">{detail.model}</DescriptionListRow>
			)}
			<DescriptionListRow label="Results and delivery">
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
	const sources = numbered.filter(({ result }) => feedback.basis.includes(result.id));
	return (
		<DescriptionList variant="compact" size="sm">
			<DescriptionListRow label="Destination">
				{location === undefined
					? UNKNOWN_STATUS_DEF.label
					: feedbackLocationSentence(location, item ?? null)}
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
						{sources.map(({ result, number }) => (
							<li key={result.id}>
								<span className="text-muted-foreground tabular-nums">{number}</span>{" "}
								{result.practiceName}
								<span className="text-muted-foreground">
									{` · ${definitionFor(OUTCOME_DEFS, result.outcome).label.toLowerCase()}${
										result.severity === null
											? ""
											: `, ${definitionFor(SEVERITY_DEFS, result.severity).label.toLowerCase()}`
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
