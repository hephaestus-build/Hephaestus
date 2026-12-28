import { useInfiniteQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import { listReviewsInfiniteOptions } from "@/api/@tanstack/react-query.gen";
import { useReviewReadiness } from "@/areas/practices/hooks/use-review-readiness";
import { REVIEWABLE_ON_DEMAND } from "@/areas/reviews/admin/practice-reviews/job-utils";
import {
	parsePracticeReviewLevels,
	practiceReviewsHead,
	reviewLevel,
} from "@/areas/reviews/admin/practice-reviews/review-levels";
import { queueTotal } from "@/areas/reviews/admin/practice-reviews/review-queue";
import {
	ACTIVE_REVIEW_POLL_MS,
	REVIEW_PAGE_SIZE,
	type ReviewsSearch,
	reviewsQuery,
	reviewsSearchSchema,
} from "@/areas/reviews/admin/practice-reviews/review-search";
import { ReviewQueueNow } from "@/areas/reviews/admin/practice-reviews/ReviewQueueNow";
import { ReviewRepositoryDialog } from "@/areas/reviews/admin/practice-reviews/ReviewRepositoryDialog";
import { ReviewsPage } from "@/areas/reviews/admin/practice-reviews/ReviewsPage";
import { usePracticeReviewQueue } from "@/areas/reviews/hooks/use-practice-review-overview";
import { useRequestPracticeReview } from "@/areas/reviews/hooks/use-request-practice-review";
import { useReviewRepository } from "@/areas/reviews/hooks/use-review-repository";
import { useReviewScopeSources } from "@/areas/reviews/hooks/use-review-scope-sources";
import { useScopeRecordFilter } from "@/areas/reviews/hooks/use-scope-record-filter";
import { ReviewRequestedNotice } from "@/areas/reviews/practice-trace/ReviewRequestedNotice";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { reviewReadinessTone } from "@/components/practice-vocabulary/review-readiness";
import { isActiveReview } from "@/components/practice-vocabulary/review-status-defs";
import { ReviewReadinessBanner } from "@/components/practice-vocabulary/ReviewReadinessBanner";
import { useSearchState } from "@/lib/search-params";
import { pagedListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { loadedPages, offsetPageParams } from "@/runtime/tanstack-query/list-pages";
import { BACKGROUND_POLL_MS } from "@/runtime/tanstack-query/query-defaults";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { RequestOutcome } from "./-PracticeReviewDrawer";
import { ReviewDiagnostics } from "./-ReviewDiagnostics";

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
	const readiness = useReviewReadiness(workspaceSlug);
	const queue = usePracticeReviewQueue(workspaceSlug);
	const stopped =
		readiness !== undefined && !["ready", "checking"].includes(reviewReadinessTone(readiness));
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
			{stopped && <ReviewReadinessBanner workspaceSlug={workspaceSlug} readiness={readiness} />}
			{(queue.status !== "ready" || queueTotal(queue.queue) > 0) && (
				<ReviewQueueNow workspaceSlug={workspaceSlug} state={queue} />
			)}
			<ReviewDiagnostics />
			<ReviewsPage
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
								<DetailStackLink entry={reviewLevel(repositoryReview.startedReviewId)} single />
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
