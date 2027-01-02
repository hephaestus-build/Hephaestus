import {
	lazyRouteComponent,
	Link,
	linkOptions,
	useLocation,
	useNavigate,
} from "@tanstack/react-router";
import { Suspense, useState } from "react";

import type { GroupRef, LearningOutcome } from "@/api/types.gen";
import { ProfileReviewLevel } from "@/areas/reviews/checks/summary/ProfileReviewLevel";
import { usePracticeProfileReviews } from "@/areas/reviews/hooks/use-practice-profile-reviews";
import type { ReviewPlace } from "@/areas/reviews/runs/live-review/review-place";
import type { ReviewPracticeFilters } from "@/areas/reviews/runs/ReviewPracticeTable";
import { useDetailLink } from "@/components/patterns/details/detail-link";
import { ROW_LINK_CLASS, RowLinkArrow } from "@/components/patterns/results/RecordRow";
import { LevelLoading } from "@/components/patterns/status/LevelStates";
import { InlineLink } from "@/components/ui/inline-link";
import { useLearningOutcomes } from "@/modules/learning/outcomes/use-learning-outcomes";

import { LiveReviewContent } from "./-LiveReviewContent";
import { OwnCheckDetail } from "./-OwnCheckDetail";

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
	const learning = useLearningOutcomes(workspaceSlug);
	const outcomes = learning.status === "ready" ? learning.outcomes : [];
	const [filters, setFilters] = useState<ReviewPracticeFilters>({});
	const selected =
		open.status === "ready" && open.detail.review.id === reviewId
			? open.detail.checks.find((check) => hash === `check-${check.id}`)
			: undefined;
	return (
		<>
			<ProfileReviewLevel
				openedCheckId={selected?.id}
				state={open}
				filters={filters}
				onFiltersChange={setFilters}
				groupOf={(slug) => competencyOf(outcomes, slug)}
				onOpenPractice={(key) => {
					void navigate({
						to: "/w/$workspaceSlug/learning/resources/$key",
						params: { workspaceSlug, key },
					});
				}}
				checkLink={(check) => (
					<InlineLink
						tone="action"
						className={ROW_LINK_CLASS}
						aria-label={`Open check for ${check.practiceName}`}
						render={
							<Link
								{...detailLink(
									linkOptions({
										to: "/w/$workspaceSlug/reviews/$reviewId",
										params: { workspaceSlug, reviewId },
										hash: `check-${check.id}`,
									}),
								)}
							/>
						}
					>
						Open check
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
					<OwnCheckDetail
						workspaceSlug={workspaceSlug}
						checkId={selected.id}
						practiceSlug={selected.practiceSlug}
						listed={selected}
					/>
				</section>
			)}
		</>
	);
}

/** The first competency, in the order of the workspace, that the practice helps with. */
function competencyOf(
	outcomes: readonly LearningOutcome[],
	practiceSlug: string,
): GroupRef | undefined {
	const competency = outcomes.find(
		({ type, helpedBy }) =>
			type === "COMPETENCY" && helpedBy.some(({ key }) => key === practiceSlug),
	);
	return (
		competency && {
			slug: competency.key,
			name: competency.name,
			icon: competency.icon,
			color: competency.color,
		}
	);
}

function scrollToResult(section: HTMLElement | null) {
	section?.scrollIntoView({ block: "start" });
}
