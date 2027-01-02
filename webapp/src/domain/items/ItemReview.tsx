import { Fragment, type ReactElement } from "react";
import type { GetWorkItemResponse, VisibleReference, WorkCheck } from "@/api/types.gen";
import { HephaestusMark } from "@/components/brand/HephaestusMark";
import { Section } from "@/components/patterns/page/Section";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import { PartOnly, ReviewedItem } from "@/domain/evidence/evidence-scope";
import type { ItemLinks } from "@/domain/integrations/contract/define-integration";
import { OUTCOME_DEFS } from "@/domain/reviews/outcome-defs";
import { OutcomeLegend } from "@/domain/reviews/OutcomeStrip";
import { timeAgo, formatTime, formatDate } from "@/lib/dates";
import { useNow } from "@/lib/hooks/use-now";
import { hasText } from "@/lib/text";

export type ItemReviewData = Pick<
	NonNullable<GetWorkItemResponse["outcome"]>,
	"recordedAt" | "counts" | "reviewedPerson"
> & {
	link?: ReactElement;
	checks?: readonly (WorkCheck & { evidence?: ReactElement })[];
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
	check,
	checkLink,
}: {
	check: WorkCheck;
	checkLink?: ItemLinks["checkLink"];
}) {
	const { checkId, practiceName, outcome } = check;
	return (
		<div className="flex flex-wrap items-baseline justify-between gap-x-3 gap-y-1">
			{checkLink ? (
				<InlineLink render={checkLink(checkId)} tone="action">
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
	checkLink,
	review,
	level,
	reference,
}: {
	checkLink?: ItemLinks["checkLink"];
	review: ItemReviewData;
	level: 2 | 3;
	reference: VisibleReference;
}) {
	const now = useNow();
	const checks = review.checks ?? [];
	const met = checks.filter((check) => check.outcome === "MET");
	const open = checks.filter((check) => check.outcome !== "MET");
	function rows(items: typeof checks, label: string) {
		return (
			<ul aria-label={label} className="divide-y text-sm">
				{items.map((check) => (
					<li
						id={`check-${check.checkId}`}
						key={check.checkId}
						className="grid scroll-mt-4 gap-1 py-3 first:pt-0 last:pb-0"
					>
						<ResultTitle check={check} checkLink={checkLink} />
						{!check.evidence && hasText(check.explanation) && (
							<p className="wrap-anywhere whitespace-pre-wrap">{check.explanation}</p>
						)}
						<ReviewedItem value={reference}>{check.evidence}</ReviewedItem>
					</li>
				))}
			</ul>
		);
	}
	const showCounts =
		(review.checks?.length ?? 0) <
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
					label="Practice checks in this review"
					slots={Object.entries(review.counts).map(([key, total]) => ({
						key,
						count: total,
						def: definitionFor(OUTCOME_DEFS, key),
					}))}
				/>
			)}
			{open.length > 0 && rows(open, "Practice checks")}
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

/** Only the evidence of the review, for a page that shows one part of the item. */
export function ItemPartReview({
	review,
	reference,
}: {
	review: ItemReviewData;
	reference: VisibleReference;
}) {
	return (
		<PartOnly value>
			<ReviewedItem value={reference}>
				{review.checks?.map(({ checkId, evidence }) => (
					<Fragment key={checkId}>{evidence}</Fragment>
				))}
			</ReviewedItem>
		</PartOnly>
	);
}
