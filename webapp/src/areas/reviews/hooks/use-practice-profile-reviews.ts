import { skipToken, useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import {
	getOwnReviewOptions,
	listOwnReviewsInfiniteOptions,
	listOwnReviewsInfiniteQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { ProfileReviewDetail, ReviewRef } from "@/api/types.gen";
import { ACTIVE_REVIEW_POLL_MS } from "@/areas/reviews/admin/practice-reviews/review-search";
import { useRequestPracticeReview } from "@/areas/reviews/hooks/use-request-practice-review";
import {
	PROFILE_REVIEWS_PAGE_SIZE,
	type ReviewOrder,
	reviewRangeStart,
	type ReviewTimeframe,
} from "@/areas/reviews/practice-profile/practice-profile-search";
import type { ProfileReviewListState } from "@/areas/reviews/practice-profile/ProfileReviewsLevel";
import {
	feedbackPending,
	type ReviewStatus,
} from "@/components/practice-vocabulary/review-status-defs";
import { useInvalidateOnSettle } from "@/hooks/use-invalidate-on-settle";
import { useNow } from "@/hooks/use-now";
import { type PanelState, panelState } from "@/lib/panel-state";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { offsetPageParams, pageContents } from "@/runtime/tanstack-query/list-pages";
import { BACKGROUND_POLL_MS, retryQuery } from "@/runtime/tanstack-query/query-defaults";

const CLOSED_REVIEW_LIST = {
	status: "ready",
	reviews: [],
	hasMore: false,
	isLoadingMore: false,
	onLoadMore: () => undefined,
} satisfies ProfileReviewListState;

interface ProfileReviewsRequest {
	workspaceSlug: string;
	/** True while a level that shows the list is open; a closed drawer reads nothing. */
	listOpen: boolean;
	reviewId?: string;
	itemKind?: string[];
	since?: ReviewTimeframe;
	/** Only reviews in these statuses. */
	status?: ReviewStatus[];
	/** Oldest first; absent is newest first. */
	order?: ReviewOrder;
	/** Only the reviews of this work, by its id. */
	itemId?: string;
}

/** The open review, with its results, the reader's feedback from it and what they may see of its trace. */
export type ProfileReviewOpenState = PanelState<{ detail: ProfileReviewDetail }>;

function isActive(review: ReviewRef | undefined): boolean {
	return review?.status === "QUEUED" || review?.status === "RUNNING";
}

export function usePracticeProfileReviews({
	workspaceSlug,
	listOpen,
	reviewId,
	itemKind,
	since,
	status,
	itemId,
	order,
}: ProfileReviewsRequest) {
	const now = useNow();
	const listOptions = listOwnReviewsInfiniteOptions({
		path: { workspaceSlug },
		query: {
			size: PROFILE_REVIEWS_PAGE_SIZE,
			itemKind,
			itemId,
			status,
			order,
			since: since === undefined ? undefined : reviewRangeStart(now, since),
		},
	});
	const reviewsQuery = useInfiniteQuery({
		...listOptions,
		...offsetPageParams,
		enabled: listOpen,
		refetchInterval: BACKGROUND_POLL_MS,
	});
	useQueryReadRefusal(listOptions.queryKey, reviewsQuery.isError, reviewsQuery.error);
	const reviewOptions = getOwnReviewOptions({
		path: { workspaceSlug, reviewId: reviewId ?? "" },
	});
	const reviewQuery = useQuery({
		...reviewOptions,
		queryFn: reviewId === undefined ? skipToken : reviewOptions.queryFn,
		retry: retryQuery,
		refetchInterval: ({ state: { data } }) => {
			if (isActive(data?.review)) {
				return ACTIVE_REVIEW_POLL_MS;
			}
			return feedbackPending(data?.review.feedbackAfterReview) ? BACKGROUND_POLL_MS : false;
		},
	});
	useQueryReadRefusal(reviewOptions.queryKey, reviewQuery.isError, reviewQuery.error);
	const active = isActive(reviewQuery.data?.review);

	const pausedNextPage = usePausedNextPage(listOptions.queryKey, reviewsQuery.fetchStatus);
	const list: ProfileReviewListState = listOpen
		? infiniteListState(reviewsQuery, (pages) => ({ reviews: pageContents(pages) }), pausedNextPage)
		: CLOSED_REVIEW_LIST;
	// Refresh the slower-polled list when an open review ends so its final results appear.
	useInvalidateOnSettle(reviewId, active, [
		listOwnReviewsInfiniteQueryKey({ path: { workspaceSlug } }),
	]);

	const openItemId = reviewQuery.data?.review.item.id;
	// Asking is the list's alone, so a refusal is always a toast: no level says it inline.
	const request = useRequestPracticeReview(workspaceSlug);

	// This hook outlives the open review, so an acceptance is said on a review only about its own
	// work, and never as a link to itself. A failed refresh keeps the work read before it.
	const { accepted } = request;
	const acceptedHere =
		accepted !== undefined &&
		(reviewId === undefined || (accepted.itemId === openItemId && accepted.reviewId !== reviewId))
			? accepted
			: undefined;

	const open: ProfileReviewOpenState = panelState(reviewQuery, (detail) => ({
		status: "ready" as const,
		detail,
	}));

	return {
		list,
		/** How many reviews the filters keep, from the server; absent until the first page is in. */
		total: reviewsQuery.data?.pages[0]?.totalElements,
		open,
		onReviewNow: request.ask,
		requesting: request.asking,
		/** The review the latest ask created, for the list or for the open review of the same work. */
		accepted: acceptedHere,
	};
}
