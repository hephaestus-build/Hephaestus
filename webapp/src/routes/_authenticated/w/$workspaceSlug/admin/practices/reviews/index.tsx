import { useInfiniteQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { ReviewLink } from "@/components/patterns/details/ReviewLink";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import { listReviewsInfiniteOptions } from "@/api/@tanstack/react-query.gen";
import { REVIEWABLE_ON_DEMAND } from "@/areas/reviews/admin/practice-reviews/job-utils";
import {
	parsePracticeReviewLevels,
	practiceReviewsHead,
} from "@/areas/reviews/admin/practice-reviews/review-levels";
import {
	ACTIVE_REVIEW_POLL_MS,
	REVIEW_PAGE_SIZE,
	type ReviewsSearch,
	reviewsQuery,
	reviewsSearchSchema,
} from "@/areas/reviews/admin/practice-reviews/review-search";
import { ReviewRepositoryDialog } from "@/areas/reviews/admin/practice-reviews/ReviewRepositoryDialog";
import { ReviewsPage } from "@/areas/reviews/admin/practice-reviews/ReviewsPage";
import { useRequestPracticeReview } from "@/areas/reviews/hooks/use-request-practice-review";
import { useReviewRepository } from "@/areas/reviews/hooks/use-review-repository";
import { useReviewScopeSources } from "@/areas/reviews/hooks/use-review-scope-sources";
import { useScopeRecordFilter } from "@/areas/reviews/hooks/use-scope-record-filter";
import { ReviewRequestedNotice } from "@/areas/reviews/practice-trace/ReviewRequestedNotice";
import { isActiveReview } from "@/components/practice-vocabulary/review-status-defs";
import { useSearchState } from "@/lib/search-params";
import { pagedListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { loadedPages, offsetPageParams } from "@/runtime/tanstack-query/list-pages";
import { BACKGROUND_POLL_MS } from "@/runtime/tanstack-query/query-defaults";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { RequestOutcome } from "./-PracticeReviewDrawer";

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
	const { groups, practices } = useReviewScopeSources(workspaceSlug);
	const listOptions = listReviewsInfiniteOptions({
		path: { workspaceSlug },
		query: reviewsQuery(search, REVIEW_PAGE_SIZE),
	});
	const reviewsResult = useInfiniteQuery({
		...listOptions,
		...offsetPageParams,
		// A review can start while the list is open, also when none of its reviews is active.
		refetchInterval: (query) =>
			loadedPages(query.state.data).some((page) =>
				page.content.some((review) => isActiveReview(review.status)),
			)
				? ACTIVE_REVIEW_POLL_MS
				: BACKGROUND_POLL_MS,
	});
	const pausedNextPage = usePausedNextPage(listOptions.queryKey, reviewsResult.fetchStatus);
	useQueryReadRefusal(listOptions.queryKey, reviewsResult.isError, reviewsResult.error);
	const reviews = pagedListState(reviewsResult, (row) => row.id, pausedNextPage);

	const review = useRequestPracticeReview(workspaceSlug, { showsInline: () => true });
	const repositoryReview = useReviewRepository(workspaceSlug);
	const record = useScopeRecordFilter(workspaceSlug, search);
	const front = parsePracticeReviewLevels(search.detail).at(-1);

	return (
		<>
			<ReviewsPage
				workspaceSlug={workspaceSlug}
				search={search}
				onSearchChange={updateSearch}
				reviews={reviews}
				requestReview={{
					canRequest: (item) => REVIEWABLE_ON_DEMAND.has(item.kind),
					onRequest: (itemId) => {
						repositoryReview.forget();
						review.ask(itemId);
					},
					isRequesting: (itemId) => review.asking === itemId,
				}}
				// Any row may have asked; the new review may sit outside the filters or finish before a read.
				requestOutcome={
					repositoryReview.startedReviewId === undefined ? (
						<RequestOutcome
							workspaceSlug={workspaceSlug}
							refusal={review.refusal?.outcome}
							accepted={review.accepted}
						/>
					) : (
						<ReviewRequestedNotice
							review={
								<ReviewLink
									workspaceSlug={workspaceSlug}
									reviewId={repositoryReview.startedReviewId}
									view="workspace"
								/>
							}
						/>
					)
				}
				onReviewRepository={repositoryReview.onOpen}
				groups={groups}
				practices={practices}
				record={record}
				openReviewId={front?.kind === "review" ? front.id : undefined}
			/>
			<ReviewRepositoryDialog workspaceSlug={workspaceSlug} {...repositoryReview.dialog} />
		</>
	);
}
