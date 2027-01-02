import type { ReviewSummary } from "@/api/types.gen";
import { ReviewLink } from "@/components/patterns/details/ReviewLink";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { InlineLink } from "@/components/ui/inline-link";
import { DotSeparator } from "@/components/ui/separator";
import {
	PERSONAL_OUTCOMES,
	showsTimes,
	withheldContentWords,
} from "@/domain/reviews/review-content-state";
import { REVIEW_ORIGIN_DEFS } from "@/domain/reviews/review-origin-defs";
import {
	isActiveReview,
	REVIEW_STATUS_DEFS,
	reviewStopReasonSentence,
	shownReviewStatusDef,
} from "@/domain/reviews/review-status-defs";
import { formatCalendarDate, formatDateTime } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";
import { checkCounts } from "@/modules/reviews/runs/review-saw";
import { ReviewStatusBadge } from "@/modules/reviews/runs/ReviewStatusBadge";

import { LevelBodySkeleton } from "@/components/patterns/details/drawer/LevelBodySkeleton";
import { ReviewDayTime } from "@/domain/reviews/ReviewDayTime";
import { ReviewListLink } from "@/modules/reviews/history/shared/ReviewListLink";

export interface WorkReviewListProps {
	workspaceSlug: string;
	/** The work whose reviews these are, for the way to all of them in the Reviews tab. */
	itemId: string;
	/** The newest reviews of the work, and how many it has. */
	reviews: PanelState<{ reviews: readonly ReviewSummary[]; total: number }>;
	/** Whether the history of the work also has reviews of other work that include it. */
	inOtherReviews?: boolean;
}

/**
 * Each review of one piece of work, newest first: when it was created, its state, and what it
 * observed. Each opens its own sheet, which tells the rest.
 */
export function WorkReviewList({
	workspaceSlug,
	itemId,
	reviews: state,
	inOtherReviews = false,
}: WorkReviewListProps) {
	if (state.status === "loading") {
		return <LevelBodySkeleton />;
	}
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="We could not load the reviews of this work"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	const { reviews, total } = state;
	// A review of a repository keeps the files that it did not reach, so this must not say that it read them.
	const others = inOtherReviews && (
		<p className="text-sm text-muted-foreground">
			A review of other work, such as its repository, also includes this work. State and history
			lists it.
		</p>
	);
	if (reviews.length === 0) {
		return inOtherReviews ? (
			others
		) : (
			<p className="text-sm text-muted-foreground">No reviews of this work to show.</p>
		);
	}
	return (
		<div className="flex flex-col gap-3">
			<ul aria-label="Reviews of this work" className="flex flex-col divide-y">
				{reviews.map((review) => (
					<li key={review.id} className="flex flex-col gap-1 py-3 text-sm first:pt-0">
						<WorkReview workspaceSlug={workspaceSlug} review={review} />
					</li>
				))}
			</ul>
			{total > reviews.length && (
				<InlineLink
					tone="count"
					render={
						<ReviewListLink
							workspaceSlug={workspaceSlug}
							destination={{ list: "reviews", search: { itemId } }}
						/>
					}
				>
					View all {total} reviews
				</InlineLink>
			)}
			{others}
		</div>
	);
}

function WorkReview({ workspaceSlug, review }: { workspaceSlug: string; review: ReviewSummary }) {
	const utcDay = !showsTimes(review.contentState);
	const when = utcDay ? formatCalendarDate(review.createdAt) : formatDateTime(review.createdAt);
	const origin = definitionFor(REVIEW_ORIGIN_DEFS, review.origin);
	// Whose review it is, not what started it: most reviews that an event started are personal.
	const name = review.audience === "PERSONAL" ? "Personal review" : "Review";
	return (
		<>
			<span className="flex flex-wrap items-center gap-x-2 gap-y-1">
				<InlineLink
					render={
						<ReviewLink workspaceSlug={workspaceSlug} reviewId={review.id} view="workspace" />
					}
					aria-label={`${name}, ${when}`}
				>
					{name}
				</InlineLink>
				<ReviewStatusBadge
					def={shownReviewStatusDef(
						REVIEW_STATUS_DEFS,
						review.status,
						review.progress,
						review.feedbackAfterReview,
					)}
				/>
				<span className="text-muted-foreground tabular-nums">
					<span title={origin.description}>{origin.label}</span>
					<DotSeparator inline />
					<ReviewDayTime at={review.createdAt} utcDay={utcDay} />
				</span>
			</span>
			<span className="text-muted-foreground">
				<Observed review={review} />
			</span>
		</>
	);
}

function Observed({ review }: { review: ReviewSummary }) {
	const withheld = withheldContentWords(review.contentState);
	if (withheld !== undefined) {
		return withheld;
	}
	if (review.checks === null) {
		return review.stopReason === null
			? PERSONAL_OUTCOMES
			: `${reviewStopReasonSentence(review.stopReason)} ${PERSONAL_OUTCOMES}`;
	}
	const counts = checkCounts(review.checks);
	if (counts.length > 0) {
		return counts.map(({ key, text }, index) => (
			<span key={key}>
				{index > 0 && <DotSeparator inline />}
				{text}
			</span>
		));
	}
	if (isActiveReview(review.status)) {
		return "No checks yet";
	}
	return review.stopReason === null ? "No checks" : reviewStopReasonSentence(review.stopReason);
}
