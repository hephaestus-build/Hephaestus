import { Link } from "@tanstack/react-router";
import type { ReviewSummary } from "@/api/types.gen";
import { definitionFor, statusValues } from "@/components/patterns/status/status-def";
import { OutcomeLegend, OutcomeStrip } from "@/components/practice-vocabulary/OutcomeStrip";
import {
	hasReviewOutcome,
	outcomeSlots,
} from "@/components/practice-vocabulary/review-outcome-counts";

import { type RecordTableColumn, RecordTimeCell } from "@/areas/reviews/practice-trace/RecordTable";
import {
	DELIVERY_FAMILY_DEFS,
	DELIVERY_FAMILY_STATES,
} from "@/areas/reviews/vocabulary/delivery-family-defs";
import { PracticeTableRow } from "@/areas/reviews/vocabulary/PracticeTable";
import {
	localDateOfUtcDay,
	showsTimes,
	withheldContentWords,
} from "@/areas/reviews/vocabulary/review-content-state";
import { feedbackSentence } from "@/areas/reviews/vocabulary/withholding-defs";
import { WorkIdentity } from "@/components/patterns/content/WorkIdentity";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { REVIEW_ORIGIN_DEFS } from "@/components/practice-vocabulary/review-origin-defs";
import {
	isActiveReview,
	REVIEW_STATUS_DEFS,
	reviewStopReasonSentence,
	reviewProgressWords,
	shownReviewStatusDef,
} from "@/components/practice-vocabulary/review-status-defs";
import { ReviewStatusBadge } from "@/components/practice-vocabulary/ReviewStatusBadge";
import { InlineLink } from "@/components/ui/inline-link";
import { TableCell } from "@/components/ui/table";
import { useNow } from "@/hooks/use-now";
import { durationBetween, formatCalendarDate, formatDayTime } from "@/lib/dates";
import { itemName } from "@/lib/item-kinds";
import { RecordRowActions, rowActionsColumn } from "./RecordRowActions";
import { familyCount, OUTCOME_LEGEND_LABELS } from "./review-outcomes";
import { ReviewListLink } from "./ReviewListLink";

import type { RowReviewRequest } from "./RequestReviewAction";
import { useTracked } from "./use-tracked";

export const REVIEW_SUMMARY_COLUMNS: readonly RecordTableColumn[] = [
	{ label: "Trigger", className: "w-28" },
	{ label: "Results", className: "@5xl:w-56" },
	{ label: "Feedback", className: "@5xl:w-36" },
	rowActionsColumn({ request: true }),
];

export interface ReviewSummaryRowProps {
	review: ReviewSummary;
	workspaceSlug: string;
	open?: boolean;
	traceInDrawer?: boolean;
	request?: RowReviewRequest;
}

/**
 * The date under which a list of local days puts the review: when it was asked for, or, for a
 * review whose times are UTC days, that day's local date, so the heading says the cell's day.
 */
export function reviewListedDate(review: ReviewSummary): Date {
	return showsTimes(review.contentState) ? review.createdAt : localDateOfUtcDay(review.createdAt);
}

export function ReviewSummaryRow({
	review,
	workspaceSlug,
	open = false,
	traceInDrawer = false,
	request,
}: ReviewSummaryRowProps) {
	const today = new Date(useNow());
	const name = review.item.label;
	const utcDay = !showsTimes(review.contentState);
	const when = utcDay
		? formatCalendarDate(review.createdAt)
		: formatDayTime(review.createdAt, today);
	const activeLabel = review.status === "QUEUED" ? "Waiting for " : "Elapsed ";
	const tracked = useTracked({ kind: "review", id: review.id });
	const label = itemName(review.item);
	const title = review.item.title ?? name;
	const identityOnly =
		review.contentState === "SHOWN" && review.item.title === undefined && label.endsWith(name);

	const accessibleTitle = title === name || title === label ? title : `${title}, ${name}`;
	const render = (
		<Link
			to="/w/$workspaceSlug/reviews/$reviewId"
			params={{ workspaceSlug, reviewId: review.id }}
		/>
	);
	const showCounts = review.results !== null && review.audience !== "PERSONAL";
	return (
		<PracticeTableRow
			open={open}
			link={{ text: title, name: label, render }}
			linkInCell
			action={
				<RecordRowActions
					traceAvailable={review.audience !== "PERSONAL"}
					workspaceSlug={
						traceInDrawer || review.kind === "SCAN" || review.contentState !== "SHOWN"
							? undefined
							: workspaceSlug
					}
					record={{ kind: "review", id: review.id }}
					name={`review of ${name}, ${when}`}
					request={request}
				/>
			}
			variant={tracked ? "highlighted" : undefined}
		>
			<RecordTimeCell
				status={shownReviewStatusDef(REVIEW_STATUS_DEFS, review.status, review.progress)}
				at={review.createdAt}
				statusTooltip={false}
				utcDay={utcDay}
			>
				{!utcDay && (review.completedAt != null || isActiveReview(review.status)) && (
					<span className="block text-xs text-muted-foreground tabular-nums">
						{review.completedAt ? "Duration " : activeLabel}
						{durationBetween(review.createdAt, review.completedAt ?? today)}
					</span>
				)}
			</RecordTimeCell>
			<TableCell className="align-top whitespace-normal">
				<div className="flex flex-wrap items-center gap-x-2 gap-y-1">
					<InlineLink
						render={render}
						data-row-link=""
						tone="action"
						aria-label={identityOnly ? undefined : `${accessibleTitle}, ${when}`}
					>
						{identityOnly ? (
							<>
								<WorkIdentity item={review.item} />
								<span className="sr-only">, {when}</span>
							</>
						) : (
							title
						)}
					</InlineLink>
					<ReviewMarkers review={review} />
				</div>
				{review.contentState === "SHOWN" && !identityOnly && <WorkIdentity item={review.item} />}
			</TableCell>
			<TableCell className="align-top whitespace-normal">
				<StatusBadge def={definitionFor(REVIEW_ORIGIN_DEFS, review.origin)} />
			</TableCell>
			<TableCell className="align-top whitespace-normal">
				<ReviewResults review={review} workspaceSlug={workspaceSlug} />
			</TableCell>
			<TableCell className="align-top whitespace-normal">
				{showCounts ? (
					<ReviewFeedback review={review} workspaceSlug={workspaceSlug} />
				) : (
					<span className="text-muted-foreground">—</span>
				)}
			</TableCell>
		</PracticeTableRow>
	);
}

function ReviewResults({
	review,
	workspaceSlug,
}: Pick<ReviewSummaryRowProps, "review" | "workspaceSlug">) {
	if (review.results === null || review.audience === "PERSONAL") {
		return <span className="text-muted-foreground">—</span>;
	}
	if (!hasReviewOutcome(review.results)) {
		return (
			<span className="text-muted-foreground">
				{isActiveReview(review.status) ? "No results yet" : "No results"}
			</span>
		);
	}
	return (
		<OutcomeStrip
			label={OUTCOME_LEGEND_LABELS.results}
			slots={outcomeSlots(review.results, (outcome) => (
				<ReviewListLink
					workspaceSlug={workspaceSlug}
					destination={{
						list: "results",
						search: { reviewId: review.id, outcome: [outcome] },
					}}
				/>
			))}
			afterLegend={
				review.results.notMet > 0 ? (
					<InlineLink
						render={
							<ReviewListLink
								workspaceSlug={workspaceSlug}
								destination={{ list: "problems", search: { reviewId: review.id } }}
							/>
						}
					>
						Problems
					</InlineLink>
				) : undefined
			}
		/>
	);
}

function ReviewFeedback({
	review,
	workspaceSlug,
}: Pick<ReviewSummaryRowProps, "review" | "workspaceSlug">) {
	const note = feedbackSentence(review.feedbackAfterReview, "work");
	const slots = statusValues(DELIVERY_FAMILY_DEFS).map((family) => ({
		key: family,
		def: DELIVERY_FAMILY_DEFS[family],
		...familyCount(review.feedback, family),
		link: (
			<ReviewListLink
				workspaceSlug={workspaceSlug}
				destination={{
					list: "feedback",
					search: { reviewId: review.id, state: [...DELIVERY_FAMILY_STATES[family]] },
				}}
			/>
		),
	}));
	return (
		<>
			<OutcomeLegend label={OUTCOME_LEGEND_LABELS.feedback} slots={slots} />
			{note !== undefined && <p className="text-xs text-muted-foreground">{note}</p>}
			{note === undefined && !slots.some(({ count }) => count > 0) && (
				<span className="text-muted-foreground">—</span>
			)}
		</>
	);
}

function ReviewMarkers({ review }: { review: ReviewSummary }) {
	const reason =
		review.stopReason === null ? undefined : reviewStopReasonSentence(review.stopReason);
	const progress = reviewProgressWords(review.progress);
	const withheld = withheldContentWords(review.contentState);
	return (
		<>
			{(review.status === "FAILED" ||
				review.status === "PARTIAL" ||
				isActiveReview(review.status)) && (
				<ReviewStatusBadge
					def={shownReviewStatusDef(REVIEW_STATUS_DEFS, review.status, review.progress)}
					reason={reason}
				/>
			)}
			{progress !== undefined && (
				<span className="text-xs text-muted-foreground tabular-nums">{progress}</span>
			)}
			{withheld !== undefined && <span className="text-xs text-muted-foreground">{withheld}</span>}
		</>
	);
}
