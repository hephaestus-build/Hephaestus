import type { ReviewRef } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { ItemReference } from "@/domain/items/ItemReference";
import { refText } from "@/domain/items/ladder";
import {
	endedEarly,
	OWN_REVIEW_STATUS_DEFS,
	shownReviewStatusDef,
} from "@/domain/reviews/review-status-defs";
import { formatDayTime } from "@/lib/dates";
import { useNow } from "@/lib/hooks/use-now";
import type { PanelState } from "@/lib/panel-state";
import { ReviewOriginTag } from "@/modules/reviews/runs/review-tags";
import { ReviewStatusBadge } from "@/modules/reviews/runs/ReviewStatusBadge";
import { feedbackSentences } from "@/modules/reviews/runs/shared/feedback-after-review";

export interface OwnReviewSummaryProps {
	state: PanelState<{ review: ReviewRef }>;
}

/**
 * A review of the reader's work that has no run they may see, such as one on work that they can no
 * longer open. It says how the review stands, and nothing about what it found.
 */
export function OwnReviewSummary({ state }: OwnReviewSummaryProps) {
	const now = new Date(useNow());
	if (state.status === "error") {
		return <QueryErrorAlert {...state} title="We could not load this review" />;
	}
	if (state.status === "loading") {
		return (
			<LoadingRegion label="Loading review…">
				<div className="flex flex-col gap-2">
					<Skeleton className="h-7 w-72 max-w-full" />
					<Skeleton className="h-5 w-48 max-w-full" />
				</div>
			</LoadingRegion>
		);
	}
	const { review } = state;
	const { item } = review;
	const at = review.completedAt ?? review.createdAt;
	return (
		<section className="flex min-w-0 flex-col gap-2">
			<h2 className="text-lg font-semibold" aria-label={refText(item.reference, "placed")}>
				<ItemReference
					to={item.reference}
					itemId={item.removedAt ? undefined : item.id}
					level="rich"
				/>
			</h2>
			<div className="flex flex-wrap items-center gap-x-3 gap-y-1.5 text-sm text-muted-foreground">
				<span>
					{review.completedAt === undefined ? "Created" : "Reviewed"}{" "}
					<time dateTime={at.toISOString()} className="text-foreground">
						{formatDayTime(at, now)}
					</time>
				</span>
				<ReviewStatusBadge
					def={shownReviewStatusDef(
						OWN_REVIEW_STATUS_DEFS,
						review.status,
						null,
						review.feedbackAfterReview,
					)}
				/>
				{review.origin !== "EVENT" && <ReviewOriginTag origin={review.origin} />}
			</div>
			{endedEarly(review.status) && (
				<p className="text-sm">
					{definitionFor(OWN_REVIEW_STATUS_DEFS, review.status).description}
				</p>
			)}
			{feedbackSentences(review.feedbackAfterReview, true).map((sentence) => (
				<p key={sentence} className="text-sm">
					{sentence}
				</p>
			))}
		</section>
	);
}
