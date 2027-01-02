import type { ReviewSummary } from "@/api/types.gen";
import { ReviewLink } from "@/components/patterns/details/ReviewLink";
import { definitionFor, type StatusDef } from "@/components/patterns/status/status-def";
import { refText } from "@/domain/items/ladder";

import { PracticeTableRow } from "@/components/patterns/results/RecordRow";
import {
	type RecordTableColumn,
	ROW_ACTIONS_COLUMN,
	ROW_OPEN_COLUMN,
} from "@/components/patterns/results/RecordTable";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { TableCell } from "@/components/ui/table";
import {
	localDateOfUtcDay,
	showsTimes,
	withheldContentWords,
} from "@/domain/reviews/review-content-state";
import { REVIEW_ORIGIN_DEFS } from "@/domain/reviews/review-origin-defs";
import {
	COMPLETED_WITHOUT_TEXT,
	REVIEW_STATUS_DEFS,
	reviewStopReasonSentence,
	reviewProgressWords,
	shownReviewStatusDef,
} from "@/domain/reviews/review-status-defs";
import { formatCalendarDate, formatDayTime } from "@/lib/dates";
import { useNow } from "@/lib/hooks/use-now";
import { RecordTimeCell } from "@/modules/reviews/history/shared/RecordTimeCell";
import { ReviewItemCell } from "@/modules/reviews/history/shared/ReviewItemCell";
import { ReviewStatusBadge } from "@/modules/reviews/runs/ReviewStatusBadge";

import { RecordRowActions } from "@/modules/reviews/history/RecordRowActions";
import { useTracked } from "@/modules/reviews/history/use-tracked";
import type { RowReviewRequest } from "@/modules/reviews/requests/RequestReviewAction";

export const REVIEW_SUMMARY_COLUMNS: readonly RecordTableColumn[] = [
	{ label: "Started by", className: "w-44" },
	ROW_ACTIONS_COLUMN,
	ROW_OPEN_COLUMN,
];

export interface ReviewSummaryRowProps {
	workspaceSlug: string;
	review: ReviewSummary;
	workName?: string;
	open?: boolean;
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
	workspaceSlug,
	review,
	workName,
	open = false,
	request,
}: ReviewSummaryRowProps) {
	const today = new Date(useNow());
	const name = workName ?? refText(review.item.reference, "short");
	const utcDay = !showsTimes(review.contentState);
	const when = utcDay
		? formatCalendarDate(review.createdAt)
		: formatDayTime(review.createdAt, today);
	const tracked = useTracked({ kind: "review", id: review.id });
	return (
		<PracticeTableRow
			open={open}
			link={{
				text: "Open review",
				name: `of ${name}, ${when}`,
				render: <ReviewLink workspaceSlug={workspaceSlug} reviewId={review.id} view="workspace" />,
			}}
			variant={tracked ? "highlighted" : undefined}
			action={
				<RecordRowActions
					record={{ kind: "review", id: review.id }}
					name={`review of ${name}, ${when}`}
					request={request}
				/>
			}
		>
			<RecordTimeCell
				status={shownReviewStatusDef(
					REVIEW_STATUS_DEFS,
					review.status,
					review.progress,
					review.feedbackAfterReview,
				)}
				at={review.createdAt}
				statusTooltip={false}
				utcDay={utcDay}
			/>
			<ReviewItemCell item={review.item} linked={false}>
				<ReviewMarkers review={review} />
			</ReviewItemCell>
			<TableCell className="align-top whitespace-normal">
				<StartedBy review={review} />
			</TableCell>
		</PracticeTableRow>
	);
}

export function reviewMarkers(
	review: Pick<ReviewSummary, "status" | "feedbackAfterReview">,
): StatusDef[] {
	const def = shownReviewStatusDef(
		REVIEW_STATUS_DEFS,
		review.status,
		null,
		review.feedbackAfterReview,
	);
	return review.status === "FAILED" || review.status === "PARTIAL" || def === COMPLETED_WITHOUT_TEXT
		? [def]
		: [];
}

function ReviewMarkers({ review }: { review: ReviewSummary }) {
	const reason =
		review.stopReason === null ? undefined : reviewStopReasonSentence(review.stopReason);
	const progress = reviewProgressWords(review.progress);
	const withheld = withheldContentWords(review.contentState);
	return (
		<>
			{reviewMarkers(review).map((def) => (
				<ReviewStatusBadge key={def.label} def={def} reason={reason} />
			))}
			{progress !== undefined && (
				<span className="text-xs text-muted-foreground tabular-nums">{progress}</span>
			)}
			{withheld !== undefined && <span className="text-xs text-muted-foreground">{withheld}</span>}
		</>
	);
}

/** How the review started. Its details name who asked for it. */
function StartedBy({ review }: { review: ReviewSummary }) {
	return (
		<span className="flex min-h-6 items-center">
			<StatusBadge def={definitionFor(REVIEW_ORIGIN_DEFS, review.origin)} />
		</span>
	);
}
