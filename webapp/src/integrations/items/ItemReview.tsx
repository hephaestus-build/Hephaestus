import type { ReactElement } from "react";
import type { GetWorkItemResponse, VisibleReference, WorkResult } from "@/api/types.gen";
import { HephaestusMark } from "@/components/brand/HephaestusMark";
import { Section } from "@/components/patterns/page/Section";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { OutcomeLegend } from "@/components/practice-vocabulary/OutcomeStrip";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import { useNow } from "@/hooks/use-now";
import { ReviewedItem } from "@/integrations/citations/evidence-scope";
import type { ItemLinks } from "@/integrations/define-integration";
import { timeAgo, formatTime, formatDate } from "@/lib/dates";
import { hasText } from "@/lib/text";

export type ItemReviewData = Pick<
	NonNullable<GetWorkItemResponse["outcome"]>,
	"recordedAt" | "counts" | "reviewedPerson"
> & {
	link?: ReactElement;
	results?: readonly (WorkResult & { evidence?: ReactElement })[];
};

const reviewSurface = "min-w-0 rounded-lg border bg-card p-4 text-card-foreground";

function ReviewTitle() {
	return (
		<span className="inline-flex items-center gap-2">
			<HephaestusMark />
			Hephaestus review
		</span>
	);
}

function ResultTitle({
	result,
	resultLink,
}: {
	result: WorkResult;
	resultLink?: ItemLinks["resultLink"];
}) {
	const { resultId, practiceName, outcome } = result;
	return (
		<div className="flex flex-wrap items-baseline justify-between gap-x-3 gap-y-1">
			{resultLink ? (
				<InlineLink render={resultLink(resultId)} tone="action">
					{practiceName}
				</InlineLink>
			) : (
				<span className="font-medium wrap-anywhere">{practiceName}</span>
			)}
			<StatusBadge def={definitionFor(OUTCOME_DEFS, outcome)} />
		</div>
	);
}

export function ItemReview({
	resultLink,
	review,
	level,
	reference,
}: {
	resultLink?: ItemLinks["resultLink"];
	review: ItemReviewData;
	level: 2 | 3;
	reference: VisibleReference;
}) {
	const now = useNow();
	const results = review.results ?? [];
	const met = results.filter((result) => result.outcome === "MET");
	const open = results.filter((result) => result.outcome !== "MET");
	function rows(items: typeof results, label: string) {
		return (
			<ul aria-label={label} className="divide-y text-sm">
				{items.map((result) => (
					<li
						id={`result-${result.resultId}`}
						key={result.resultId}
						className="grid scroll-mt-4 gap-1 py-3 first:pt-0 last:pb-0"
					>
						<ResultTitle result={result} resultLink={resultLink} />
						{!result.evidence && hasText(result.explanation) && (
							<p className="wrap-anywhere whitespace-pre-wrap">{result.explanation}</p>
						)}
						<ReviewedItem value={reference}>{result.evidence}</ReviewedItem>
					</li>
				))}
			</ul>
		);
	}
	const showCounts =
		(review.results?.length ?? 0) <
		Object.values(review.counts).reduce((sum, total) => sum + total, 0);
	return (
		<Section
			title={<ReviewTitle />}
			className={reviewSurface}
			level={level}
			description={
				<>
					{review.reviewedPerson && <>Review of {review.reviewedPerson.displayName}’s work · </>}
					<time
						title={`${formatDate(review.recordedAt)}, ${formatTime(review.recordedAt)}`}
						dateTime={review.recordedAt.toISOString()}
					>
						{timeAgo(review.recordedAt, now)}
					</time>
				</>
			}
			actions={
				review.link && (
					<InlineLink render={review.link} tone="action" size="sm">
						Open review
					</InlineLink>
				)
			}
			data-agent-hidden
		>
			{showCounts && (
				<OutcomeLegend
					label="Practice results in this review"
					slots={Object.entries(review.counts).map(([key, total]) => ({
						key,
						count: total,
						def: definitionFor(OUTCOME_DEFS, key),
					}))}
				/>
			)}
			{open.length > 0 && rows(open, "Practice results")}
			{met.length > 0 && (
				<Collapsible>
					<CollapsibleSummary>
						{met.length === 1 ? "1 practice met" : `${met.length} practices met`}
					</CollapsibleSummary>
					<CollapsibleContent>{rows(met, "Practices met")}</CollapsibleContent>
				</Collapsible>
			)}
		</Section>
	);
}
