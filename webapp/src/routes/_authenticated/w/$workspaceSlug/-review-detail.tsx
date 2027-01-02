import { lazyRouteComponent } from "@tanstack/react-router";
import { Suspense } from "react";

import type { ReviewPlace } from "@/areas/reviews/runs/live-review/review-place";
import { LevelLoading } from "@/components/patterns/status/LevelStates";

import { LiveReviewContent } from "./-LiveReviewContent";

/** Only an admin opens the workspace view of a review. */
const ReviewLevelRead = lazyRouteComponent(
	async () => import("./admin/practices/reviews/-PracticeReviewDrawer"),
	"ReviewLevelRead",
);

interface ReviewTarget {
	workspaceSlug: string;
	reviewId: string;
	view?: "workspace";
}

interface ReviewDetailContentProps extends ReviewTarget {
	/** The place that the address of a page names. A drawer keeps the place itself. */
	place?: ReviewPlace;
	onPlaceChange?: (place: ReviewPlace) => void;
}

export function ReviewDetailContent({
	workspaceSlug,
	reviewId,
	view,
	place,
	onPlaceChange,
}: ReviewDetailContentProps) {
	return (
		<LiveReviewContent
			key={reviewId + view}
			workspaceSlug={workspaceSlug}
			reviewId={reviewId}
			own={view !== "workspace"}
			place={place}
			onPlaceChange={onPlaceChange}
			fallback={
				view === "workspace" ? (
					// A review without workflow runs is a reading column, also on a wide page.
					<div className="max-w-3xl">
						<Suspense fallback={<LevelLoading label="Loading review…" />}>
							<ReviewLevelRead key={reviewId} workspaceSlug={workspaceSlug} reviewId={reviewId} />
						</Suspense>
					</div>
				) : undefined
			}
		/>
	);
}
