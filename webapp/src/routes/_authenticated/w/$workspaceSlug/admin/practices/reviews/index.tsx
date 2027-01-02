import { createFileRoute } from "@tanstack/react-router";
import { useReviewList } from "@/areas/reviews/runs/use-review-list";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";

import { usePracticeChoices } from "@/areas/learning/catalog/use-practice-choices";
import { useRequestPracticeReview } from "@/areas/reviews/hooks/use-request-practice-review";
import { scopeFacets } from "@/areas/reviews/runs/admin/practice-facet";
import {
	parsePracticeReviewLevels,
	practiceReviewsHead,
} from "@/areas/reviews/runs/admin/review-levels";
import {
	REVIEW_PAGE_SIZE,
	type ReviewsSearch,
	reviewsQuery,
	reviewsSearchSchema,
} from "@/areas/reviews/runs/admin/review-search";
import { ReviewsPage } from "@/areas/reviews/runs/admin/ReviewsPage";
import { REVIEWABLE_ON_DEMAND } from "@/domain/reviews/review-runs";
import { useSearchState } from "@/lib/search-params";

import { RequestOutcome } from "./-PracticeReviewDrawer";
import { useScopeRecordFilter } from "./-use-selected-record";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/practices/reviews/")({
	validateSearch: reviewsSearchSchema,
	head: practiceReviewsHead(PAGE_LABELS["all-reviews"]),
	component: ReviewsRoute,
});

function ReviewsRoute() {
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();
	const setSearch = useSearchState();
	const updateSearch = (patch: Partial<ReviewsSearch>) => {
		void setSearch((previous) => ({ ...previous, ...patch }), { replace: true });
	};
	const { groups, practices } = scopeFacets(usePracticeChoices(workspaceSlug));
	const reviews = useReviewList(workspaceSlug, reviewsQuery(search, REVIEW_PAGE_SIZE));

	const review = useRequestPracticeReview(workspaceSlug, { showsInline: () => true });
	const record = useScopeRecordFilter(workspaceSlug, search);
	const front = parsePracticeReviewLevels(search.detail).at(-1);

	return (
		<ReviewsPage
			workspaceSlug={workspaceSlug}
			search={search}
			onSearchChange={updateSearch}
			reviews={reviews}
			requestReview={{
				canRequest: (item) => REVIEWABLE_ON_DEMAND.has(item.kind),
				onRequest: review.ask,
				isRequesting: (itemId) => review.asking === itemId,
			}}
			// Any row may have asked; the new review may sit outside the filters or finish before a read.
			requestOutcome={
				<RequestOutcome
					workspaceSlug={workspaceSlug}
					refusal={review.refusal?.outcome}
					accepted={review.accepted}
				/>
			}
			groups={groups}
			practices={practices}
			record={record}
			openReviewId={front?.kind === "review" ? front.id : undefined}
		/>
	);
}
