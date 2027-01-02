import { Fragment, type ReactElement } from "react";
import type { GetWorkItemResponse, VisibleReference } from "@/api/types.gen";
import { HephaestusMark } from "@/components/brand/HephaestusMark";
import { Section } from "@/components/patterns/page/Section";
import type { StatusDef } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import { PartOnly, ReviewedItem } from "@/domain/evidence/evidence-scope";
import type { ItemLinks } from "@/domain/integrations/contract/define-integration";
import { OutcomeLegend, type OutcomeStripSlot } from "@/domain/reviews/OutcomeStrip";
import { timeAgo, formatTime, formatDate } from "@/lib/dates";
import { useNow } from "@/lib/hooks/use-now";
import { hasText } from "@/lib/text";

/** One answer of the review, already in words. */
export interface ItemAnswer {
	checkId: string;
	question: string;
	result: StatusDef;
	/** Why the question has no answer. */
	note?: string;
	/** Where the answer stands: what needs a look comes first, and the last two are folded. */
	group: "TO_LOOK_AT" | "ANSWERED" | "AS_EXPECTED" | "DOES_NOT_APPLY";
	explanation?: string;
	/** What the answer rests on. It says the explanation itself, at its place in the work. */
	evidence?: ReactElement;
}

export type ItemReviewData = Pick<
	NonNullable<GetWorkItemResponse["outcome"]>,
	"recordedAt" | "reviewedPerson"
> & {
	counts: readonly OutcomeStripSlot[];
	link?: ReactElement;
	/** Absent in the review of another person, which has only counts. */
	checks?: readonly ItemAnswer[];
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

function AnswerTitle({
	answer: { checkId, question, result },
	checkLink,
}: {
	answer: ItemAnswer;
	checkLink?: ItemLinks["checkLink"];
}) {
	return (
		<div className="flex flex-wrap items-baseline justify-between gap-x-3 gap-y-1">
			{checkLink ? (
				<InlineLink render={checkLink(checkId)} tone="action">
					{question}
				</InlineLink>
			) : (
				<span className="font-medium wrap-anywhere">{question}</span>
			)}
			<StatusBadge def={result} wrap />
		</div>
	);
}

function Fold({ label, children }: { label: string; children: ReactElement }) {
	return (
		<Collapsible>
			<CollapsibleSummary>{label}</CollapsibleSummary>
			<CollapsibleContent>{children}</CollapsibleContent>
		</Collapsible>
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
	const inGroup = (group: ItemAnswer["group"]) => checks.filter((check) => check.group === group);
	const open = [...inGroup("TO_LOOK_AT"), ...inGroup("ANSWERED")];
	const expected = inGroup("AS_EXPECTED");
	const unasked = inGroup("DOES_NOT_APPLY");
	function rows(items: typeof checks, label: string) {
		return (
			<ul aria-label={label} className="divide-y text-sm">
				{items.map((check) => (
					<li
						id={`check-${check.checkId}`}
						key={check.checkId}
						className="grid scroll-mt-4 gap-1 py-3 first:pt-0 last:pb-0"
					>
						<AnswerTitle answer={check} checkLink={checkLink} />
						{check.note !== undefined && (
							<p className="text-xs text-muted-foreground">{check.note}</p>
						)}
						{!check.evidence && hasText(check.explanation) && (
							<p className="wrap-anywhere whitespace-pre-wrap">{check.explanation}</p>
						)}
						<ReviewedItem value={reference}>{check.evidence}</ReviewedItem>
					</li>
				))}
			</ul>
		);
	}
	const showCounts = checks.length < review.counts.reduce((sum, { count }) => sum + count, 0);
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
			{showCounts && <OutcomeLegend label="Answers in this review" slots={review.counts} />}
			{open.length > 0 && rows(open, "Checks")}
			{expected.length > 0 && (
				<Fold
					label={`As expected: ${expected.length === 1 ? "1 answer" : `${expected.length} answers`}`}
				>
					{rows(expected, "As expected")}
				</Fold>
			)}
			{unasked.length > 0 && (
				<Fold
					label={`Does not apply: ${unasked.length === 1 ? "1 Check" : `${unasked.length} Checks`}`}
				>
					{rows(unasked, "Does not apply")}
				</Fold>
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
