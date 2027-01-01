import type { ReviewSummary } from "@/api/types.gen";
import { ReviewLink } from "@/components/patterns/details/ReviewLink";
import { definitionFor, type StatusDef } from "@/components/patterns/status/status-def";
import { refText } from "@/integrations/items/ladder";

import { type RecordTableColumn, RecordTimeCell } from "@/areas/reviews/practice-trace/RecordTable";
import { ReviewItemCell } from "@/areas/reviews/practice-trace/ReviewDayTable";
import { PracticeTableRow } from "@/areas/reviews/vocabulary/PracticeTable";
import {
	localDateOfUtcDay,
	showsTimes,
	withheldContentWords,
} from "@/areas/reviews/vocabulary/review-content-state";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { REVIEW_ORIGIN_DEFS } from "@/components/practice-vocabulary/review-origin-defs";
import {
	COMPLETED_WITHOUT_TEXT,
	REVIEW_STATUS_DEFS,
	reviewStopReasonSentence,
	reviewProgressWords,
	shownReviewStatusDef,
} from "@/components/practice-vocabulary/review-status-defs";
import { ReviewStatusBadge } from "@/components/practice-vocabulary/ReviewStatusBadge";
import { TableCell } from "@/components/ui/table";
import { useNow } from "@/hooks/use-now";
import { formatCalendarDate, formatDayTime } from "@/lib/dates";

import { RecordRowActions, ROW_ACTIONS_COLUMN, ROW_OPEN_COLUMN } from "./RecordRowActions";
import type { RowReviewRequest } from "./RequestReviewAction";
import { useTracked } from "./use-tracked";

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
					rowId={review.id}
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
