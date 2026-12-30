import { PulseIcon } from "@primer/octicons-react";
import type { ReactNode } from "react";
import { LoadingRegion } from "@/components/ui/loading-region";

import { LoadMore, LOADING_MORE_ROWS } from "@/components/patterns/results/LoadMore";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";

import { Skeleton } from "@/components/ui/skeleton";

import type { ReviewEntry, ReviewFeedState } from "./reviews";
import { ReviewTimeline, type ReviewTimelineProps } from "./ReviewTimeline";

export interface ReviewFeedProps extends Pick<
	ReviewTimelineProps,
	| "ownEvidence"
	| "renderFeedback"
	| "showPracticeName"
	| "openOnArrival"
	| "selectedResultId"
	| "marksSearchMatches"
	| "renderObservation"
> {
	feed: ReviewFeedState;
	/**
	 * The reviews this surface shows, when they are not simply the feed's — a practice's own level
	 * narrows them to its results.
	 */
	reviews?: ReviewEntry[];
	skeletonRows: number;
	emptyTitle: string;
	emptyDescription: string;
	/** A way out of a narrowing that left the feed empty. */
	emptyAction?: ReactNode;
}

export function ReviewFeed({
	feed,
	reviews,
	skeletonRows,
	ownEvidence,
	renderFeedback,
	showPracticeName,
	openOnArrival,
	selectedResultId,
	marksSearchMatches,
	renderObservation,
	emptyTitle,
	emptyDescription,
	emptyAction,
}: ReviewFeedProps) {
	if (feed.status === "error") {
		return (
			<QueryErrorAlert
				error={feed.error}
				title="We could not load reviews"
				pending={feed.pending}
				onRetry={feed.onRetry}
			/>
		);
	}
	if (feed.status === "loading") {
		return <ReviewFeedSkeleton rows={skeletonRows} />;
	}
	const shown = reviews ?? feed.reviews;
	const loadingMore = feed.isLoadingMore ? LOADING_MORE_ROWS : undefined;
	// Refresh failures must preserve loaded reviews and pending responses, with a stale-data warning.
	const refreshAlert =
		feed.refreshFailure === undefined ? undefined : (
			<QueryErrorAlert
				error={feed.refreshFailure.error}
				title="We could not refresh reviews"
				pending={feed.refreshFailure.pending}
				onRetry={feed.refreshFailure.onRetry}
				className="mb-4"
			/>
		);

	// Filtered loaded pages cannot prove the whole feed empty while earlier pages remain.
	if (shown.length === 0 && feed.hasMore) {
		return (
			<div className="flex flex-col items-start gap-2">
				{refreshAlert}
				<p className="text-sm text-muted-foreground">
					The latest reviews have no observations here.
				</p>
				{emptyAction}
				{/* The earlier reviews will appear here, so their placeholders do. */}
				{loadingMore !== undefined && <ReviewTimeline reviews={[]} loadingMore={loadingMore} />}
				<LoadMore {...feed} items="earlier reviews" />
			</div>
		);
	}
	if (shown.length === 0) {
		return (
			<>
				{refreshAlert}
				<EmptyState
					variant="plain"
					icon={<PulseIcon />}
					title={emptyTitle}
					description={emptyDescription}
					action={emptyAction}
				/>
			</>
		);
	}
	return (
		<>
			{refreshAlert}
			<ReviewTimeline
				reviews={shown}
				ownEvidence={ownEvidence}
				renderFeedback={renderFeedback}
				showPracticeName={showPracticeName}
				openOnArrival={openOnArrival}
				selectedResultId={selectedResultId}
				marksSearchMatches={marksSearchMatches}
				renderObservation={renderObservation}
				continues={feed.hasMore}
				loadingMore={loadingMore}
			/>
			<LoadMore {...feed} items="earlier reviews" />
		</>
	);
}

export function ReviewFeedSkeleton({ rows }: { rows: number }) {
	return (
		<LoadingRegion label="Loading reviews…">
			<div className="flex flex-col gap-2.5">
				{Array.from({ length: rows }, (_, index) => (
					<Skeleton key={index} className="h-24 w-full" />
				))}
			</div>
		</LoadingRegion>
	);
}
