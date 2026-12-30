import { Link, useNavigate } from "@tanstack/react-router";
import { useState } from "react";
import { z } from "zod";

import { usePracticeProfileReviews } from "@/areas/reviews/hooks/use-practice-profile-reviews";
import { usePracticeStandings } from "@/areas/reviews/hooks/use-practice-standings";
import { ProfileReviewLevel } from "@/areas/reviews/practice-profile/ProfileReviewLevel";
import type { ReviewPracticeFilters } from "@/areas/reviews/practice-trace/ReviewPracticeTable";
import { ROW_LINK_CLASS, RowLinkArrow } from "@/areas/reviews/vocabulary/PracticeTable";
import type { DetailAddress, DetailView } from "@/components/patterns/details/DetailBoundary";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import { practiceLevel } from "@/components/practice-vocabulary/practice-profile-address";
import { InlineLink } from "@/components/ui/inline-link";

import { LiveReviewContent, type ReviewPlace } from "./-LiveReviewContent";
import { ReviewLevelRead } from "./admin/practices/reviews/-PracticeReviewDrawer";

export const reviewSearch = z.object({
	view: z.literal("workspace").optional(),
	/** The open workflow run, check or step of the review. */
	step: z.string().optional(),
	/** The open part of the reviewed work. */
	part: z.string().optional(),
});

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

export function reviewDetail(
	address: DetailAddress,
	workspaceSlug: string,
	isAdmin: boolean,
): DetailView | undefined {
	const prefix = `/w/${encodeURIComponent(workspaceSlug)}/reviews/`;
	if (!address.pathname.startsWith(prefix) || address.hash !== "") {
		return;
	}
	const id = z.guid().safeParse(address.pathname.slice(prefix.length));
	const search = reviewSearch.strict().safeParse(address.search);
	if (!id.success || !search.success || (search.data.view === "workspace" && !isAdmin)) {
		return;
	}
	return {
		title: "Review",
		content: (
			<ReviewDetailContent
				workspaceSlug={workspaceSlug}
				reviewId={id.data}
				view={search.data.view}
			/>
		),
	};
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
						<ReviewLevelRead key={reviewId} workspaceSlug={workspaceSlug} reviewId={reviewId} />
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
	const { open } = usePracticeProfileReviews({ workspaceSlug, reviewId, listOpen: false });
	const { groups, practiceStandings } = usePracticeStandings(workspaceSlug);
	const [filters, setFilters] = useState<ReviewPracticeFilters>({});
	return (
		<ProfileReviewLevel
			state={open}
			filters={filters}
			onFiltersChange={setFilters}
			groupOf={(slug) => {
				const groupSlug = practiceStandings.find((practice) => practice.slug === slug)?.groupSlug;
				return groups.find((group) => group.slug === groupSlug);
			}}
			onOpenPractice={(slug) => {
				void navigate({
					to: "/w/$workspaceSlug/practices",
					params: { workspaceSlug },
					search: { view: "yours", ...detailSearch(practiceLevel(slug)) },
				});
			}}
			observationLink={(result) => (
				<InlineLink
					className={ROW_LINK_CLASS}
					aria-label={`Open observation for ${result.practiceName}`}
					render={
						<Link
							to="/w/$workspaceSlug/practices"
							params={{ workspaceSlug }}
							search={{
								view: "yours",
								...detailSearch(practiceLevel(result.practiceSlug)),
								practiceTab: "results",
								observation: result.id,
								observationWork: result.item.id,
							}}
						/>
					}
				>
					Open observation
					<RowLinkArrow />
				</InlineLink>
			)}
		/>
	);
}
