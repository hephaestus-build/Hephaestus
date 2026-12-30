import { Link, linkOptions, useLocation, useNavigate } from "@tanstack/react-router";
import { useState } from "react";
import { z } from "zod";

import { useQuery } from "@tanstack/react-query";
import { listReviewedPracticesOptions } from "@/api/@tanstack/react-query.gen";
import { usePracticeProfileReviews } from "@/areas/reviews/hooks/use-practice-profile-reviews";
import { ProfileReviewLevel } from "@/areas/reviews/practice-profile/ProfileReviewLevel";
import type { ReviewPracticeFilters } from "@/areas/reviews/practice-trace/ReviewPracticeTable";
import { ROW_LINK_CLASS, RowLinkArrow } from "@/areas/reviews/vocabulary/PracticeTable";
import {
	useDetailLink,
	type DetailAddress,
	type DetailView,
} from "@/components/patterns/details/DetailBoundary";
import { InlineLink } from "@/components/ui/inline-link";

import { OwnObservationDetail } from "./-OwnObservationDetail";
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
	if (!address.pathname.startsWith(prefix)) {
		return;
	}
	if (
		address.hash !== "" &&
		(!address.hash.startsWith("result-") || !z.guid().safeParse(address.hash.slice(7)).success)
	) {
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
	return view === "workspace" ? (
		<ReviewLevelRead key={reviewId} workspaceSlug={workspaceSlug} reviewId={reviewId} />
	) : (
		<OwnReview key={reviewId} workspaceSlug={workspaceSlug} reviewId={reviewId} />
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
