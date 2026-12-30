import {
	lazyRouteComponent,
	Link,
	linkOptions,
	useLocation,
	useNavigate,
} from "@tanstack/react-router";
import { Suspense, useState } from "react";

import { useQuery } from "@tanstack/react-query";
import { listReviewedPracticesOptions } from "@/api/@tanstack/react-query.gen";
import { usePracticeProfileReviews } from "@/areas/reviews/hooks/use-practice-profile-reviews";
import { ProfileReviewLevel } from "@/areas/reviews/practice-profile/ProfileReviewLevel";
import type { ReviewPracticeFilters } from "@/areas/reviews/practice-trace/ReviewPracticeTable";
import { ROW_LINK_CLASS, RowLinkArrow } from "@/areas/reviews/vocabulary/PracticeTable";
import { useDetailLink } from "@/components/patterns/details/DetailBoundary";
import { InlineLink } from "@/components/ui/inline-link";
import { LevelLoading } from "@/integrations/levels/LevelStates";

import { LiveReviewContent } from "./-LiveReviewContent";
import { OwnObservationDetail } from "./-OwnObservationDetail";
import type { ReviewPlace } from "./-review-search";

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
				// A review without workflow runs is a reading column, also on a wide page.
				<div className="max-w-3xl">
					{view === "workspace" ? (
						<Suspense fallback={<LevelLoading label="Loading review…" />}>
							<ReviewLevelRead key={reviewId} workspaceSlug={workspaceSlug} reviewId={reviewId} />
						</Suspense>
					) : (
						<OwnReview key={reviewId} workspaceSlug={workspaceSlug} reviewId={reviewId} />
					)}
				</div>
			}
		/>
	);
}

function OwnReview({ workspaceSlug, reviewId }: ReviewTarget) {
	const navigate = useNavigate();
	const detailLink = useDetailLink();
	const hash = useLocation({ select: (location) => (location.maskedLocation ?? location).hash });
	const { open } = usePracticeProfileReviews({ workspaceSlug, reviewId, listOpen: false });
	const practices = useQuery(listReviewedPracticesOptions({ path: { workspaceSlug } }));
	const [filters, setFilters] = useState<ReviewPracticeFilters>({});
	const selected =
		open.status === "ready" && open.detail.review.id === reviewId
			? open.detail.results.find((result) => hash === `result-${result.id}`)
			: undefined;
	return (
		<>
			<ProfileReviewLevel
				openedObservationId={selected?.id}
				state={open}
				filters={filters}
				onFiltersChange={setFilters}
				groupOf={(slug) =>
					practices.data?.find((practice) => practice.slug === slug)?.group ?? undefined
				}
				onOpenPractice={(slug) => {
					void navigate(
						detailLink(
							linkOptions({
								to: "/w/$workspaceSlug/practices/$practiceSlug",
								params: { workspaceSlug, practiceSlug: slug },
							}),
						),
					);
				}}
				observationLink={(result) => (
					<InlineLink
						tone="action"
						className={ROW_LINK_CLASS}
						aria-label={`Open observation for ${result.practiceName}`}
						render={
							<Link
								{...detailLink(
									linkOptions({
										to: "/w/$workspaceSlug/reviews/$reviewId",
										params: { workspaceSlug, reviewId },
										hash: `result-${result.id}`,
									}),
								)}
							/>
						}
					>
						Open observation
						<RowLinkArrow />
					</InlineLink>
				)}
			/>
			{selected && (
				<section
					key={selected.id}
					id={hash}
					className="mt-6 grid min-w-0 scroll-mt-4 gap-3"
					ref={scrollToResult}
				>
					<h2 className="text-base font-semibold wrap-anywhere">{selected.practiceName}</h2>
					<OwnObservationDetail
						workspaceSlug={workspaceSlug}
						resultId={selected.id}
						practiceSlug={selected.practiceSlug}
						listed={selected}
					/>
				</section>
			)}
		</>
	);
}

function scrollToResult(section: HTMLElement | null) {
	section?.scrollIntoView({ block: "start" });
}
