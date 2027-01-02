import { createFileRoute } from "@tanstack/react-router";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { useReviewList } from "@/modules/reviews/history/use-review-list";

import { useSearchState } from "@/lib/search-params";
import { usePracticeChoices } from "@/modules/learning/entry/use-practice-choices";
import {
	REVIEW_PAGE_SIZE,
	type ReviewsSearch,
	reviewsQuery,
	reviewsSearchSchema,
} from "@/modules/reviews/history/lists/review-search";
import { ReviewsPage } from "@/modules/reviews/history/lists/ReviewsPage";
import { practiceFacet } from "@/modules/reviews/history/practice-facet";
import {
	parsePracticeReviewLevels,
	practiceReviewsHead,
} from "@/modules/reviews/history/review-levels";
import { REVIEWABLE_ON_DEMAND } from "@/modules/reviews/history/review-runs";
import { useRequestPracticeReview } from "@/modules/reviews/runs/use-request-practice-review";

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
	const practices = practiceFacet(usePracticeChoices(workspaceSlug));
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
			practices={practices}
			record={record}
			openReviewId={front?.kind === "review" ? front.id : undefined}
		/>
	);
}
