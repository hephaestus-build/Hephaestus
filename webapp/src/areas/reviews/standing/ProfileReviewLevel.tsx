import type { ReactNode } from "react";
import {
	feedbackSentence,
	feedbackSentenceAfterEarlyEnd,
} from "@/areas/reviews/vocabulary/withholding-defs";

import type { GroupRef, ProfileReviewDetail, ResultList } from "@/api/types.gen";
import { ReviewOrdinalTag, ReviewOriginTag } from "@/areas/reviews/practice-trace/review-tags";
import {
	type ReviewPracticeFilters,
	ReviewPracticeTable,
	ReviewPracticeTableSkeleton,
} from "@/areas/reviews/practice-trace/ReviewPracticeTable";
import { DetailDrawerHeader } from "@/components/patterns/details/drawer/DetailDrawerHeader";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import {
	endedEarly,
	isActiveReview,
	shownReviewStatusDef,
	OWN_REVIEW_STATUS_DEFS,
	type ReviewStatus,
} from "@/components/practice-vocabulary/review-status-defs";
import { ReviewStatusBadge } from "@/components/practice-vocabulary/ReviewStatusBadge";
import { ItemReference } from "@/integrations/items/ItemReference";
import { refText } from "@/integrations/items/sentence";

import { DrawerBody, DrawerTitle } from "@/components/ui/drawer";

import { Separator } from "@/components/ui/separator";
import { useNow } from "@/hooks/use-now";
import { formatDayTime } from "@/lib/dates";

import type { PanelState } from "@/lib/panel-state";

export type ProfileReviewDetailState = PanelState<{ detail: ProfileReviewDetail }>;

export interface ProfileReviewLevelProps {
	nested?: boolean;
	path?: LevelPath;
	state: ProfileReviewDetailState;
	positionOnWork?: number;
	/** How many reviews the work has, when the list knows: "Review 2 of 3". */
	totalOnWork?: number;
	groupOf: (practiceSlug: string) => GroupRef | undefined;
	onOpenPractice: (practiceSlug: string) => void;
	filters: ReviewPracticeFilters;
	onFiltersChange: (filters: ReviewPracticeFilters) => void;
	observationLink?: (result: ResultList) => ReactNode;
	/** The observation open in a practice level over this review, which its row marks. */
	openedObservationId?: string;
}

const SKELETON_ROWS = 4;

function emptyMessage(status: ReviewStatus): string {
	if (isActiveReview(status)) {
		return "Observations appear here as the review reaches each practice.";
	}
	return endedEarly(status)
		? "There is no observation to show."
		: "This review recorded no observations about your work.";
}

export function ProfileReviewLevel({
	nested,
	path,
	state,
	positionOnWork,
	totalOnWork,
	groupOf,
	onOpenPractice,
	filters,
	onFiltersChange,
	observationLink,
	openedObservationId,
}: ProfileReviewLevelProps) {
	const detail = state.status === "ready" ? state.detail : undefined;

	let body: ReactNode;
	if (state.status === "error") {
		body = (
			<QueryErrorAlert
				error={state.error}
				title="We could not load this review"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	} else if (state.status === "loading") {
		body = <ReviewPracticeTableSkeleton rows={SKELETON_ROWS} />;
	} else {
		// The review lists every practice it reached for the reader, and nothing else: that is the
		// most a developer wants from one review. What it noticed on the work stays in the admin trace.
		// The feedback the review gave sits with its observation in the practice, where it can be
		// read and answered; a list of it here could not be narrowed, so the review leaves it out.
		const { review, results } = state.detail;
		body = (
			<ReviewPracticeTable
				results={results}
				groupOf={groupOf}
				filters={filters}
				onFiltersChange={onFiltersChange}
				onOpenPractice={onOpenPractice}
				observationLink={observationLink}
				openedObservationId={openedObservationId}
				emptyMessage={emptyMessage(review.status)}
			/>
		);
	}

	const head = (
		<ReviewHead
			detail={detail}
			positionOnWork={positionOnWork}
			totalOnWork={totalOnWork}
			inline={path === undefined}
		/>
	);
	if (path === undefined) {
		return (
			<div className="flex min-w-0 flex-col gap-4">
				{head}
				<Separator />
				{body}
			</div>
		);
	}
	return (
		<>
			<DetailDrawerHeader nested={nested} path={path} current="Review">
				{head}
			</DetailDrawerHeader>
			<DrawerBody className="flex flex-col gap-4 pt-2">
				{/* The rule between what was reviewed and what the review found. */}
				<Separator />
				{body}
			</DrawerBody>
		</>
	);
}

interface ReviewHeadProps {
	inline: boolean;
	detail: ProfileReviewDetail | undefined;
	positionOnWork: number | undefined;
	totalOnWork: number | undefined;
}

function ReviewHead({ detail, positionOnWork, totalOnWork, inline }: ReviewHeadProps) {
	const today = new Date(useNow());
	const review = detail?.review;
	const item = review?.item;
	const title = item ? (
		<ItemReference to={item.reference} itemId={item.removedAt ? undefined : item.id} level="rich" />
	) : (
		"Review"
	);
	const early = review !== undefined && endedEarly(review.status);
	const sentence = early ? feedbackSentenceAfterEarlyEnd : feedbackSentence;
	const work = sentence(review?.feedbackAfterReview, "work");
	const personal = sentence(review?.feedbackAfterReview, "personal");
	const at = review?.completedAt ?? review?.createdAt;
	return (
		<div className="flex min-w-0 flex-1 flex-col gap-2">
			{inline ? (
				<h2
					className="text-lg font-semibold"
					aria-label={item && refText(item.reference, "placed")}
				>
					{title}
				</h2>
			) : (
				<DrawerTitle size="lg" aria-label={item && refText(item.reference, "placed")}>
					{title}
				</DrawerTitle>
			)}
			<div className="flex flex-wrap items-center gap-x-3 gap-y-1.5 text-sm text-muted-foreground">
				{at && (
					<span>
						{review !== undefined && review.completedAt === undefined ? "Created" : "Reviewed"}{" "}
						<time dateTime={at.toISOString()} className="text-foreground">
							{formatDayTime(at, today)}
						</time>
					</span>
				)}
				{review && (
					<ReviewStatusBadge
						def={shownReviewStatusDef(
							OWN_REVIEW_STATUS_DEFS,
							review.status,
							null,
							review.feedbackAfterReview,
						)}
					/>
				)}
				{review !== undefined && review.origin !== "EVENT" && (
					<ReviewOriginTag origin={review.origin} />
				)}
				<ReviewOrdinalTag position={positionOnWork} total={totalOnWork} />
			</div>
			{early && (
				<p className="text-sm">
					{definitionFor(OWN_REVIEW_STATUS_DEFS, review.status).description}
				</p>
			)}
			{work !== undefined && <p className="text-sm">{work}</p>}
			{personal !== undefined && <p className="text-sm">{personal}</p>}
		</div>
	);
}
