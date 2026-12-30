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

import { RunReview } from "./-RunReview";
import { ReviewLevelRead } from "./admin/practices/reviews/-PracticeReviewDrawer";

export const reviewSearch = z.object({ view: z.literal("workspace").optional() });

interface ReviewTarget {
	workspaceSlug: string;
	reviewId: string;
	view?: "workspace";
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

export function ReviewDetailContent({ workspaceSlug, reviewId, view }: ReviewTarget) {
	return (
		<RunReview
			key={reviewId + view}
			workspaceSlug={workspaceSlug}
			reviewId={reviewId}
			own={view !== "workspace"}
			fallback={
				view === "workspace" ? (
					<ReviewLevelRead key={reviewId} workspaceSlug={workspaceSlug} reviewId={reviewId} />
				) : (
					<OwnReview key={reviewId} workspaceSlug={workspaceSlug} reviewId={reviewId} />
				)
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
