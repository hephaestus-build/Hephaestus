import { useInfiniteQuery } from "@tanstack/react-query";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { listOwnGroupReviewsInfiniteOptions } from "@/api/@tanstack/react-query.gen";
import type { PracticeStanding } from "@/api/types.gen";
import {
	EMPTY_REVIEW_FEED,
	type ReviewFeedState,
	reviewFeedState,
} from "@/areas/reviews/profile/reviews";
import { usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { offsetPageParams } from "@/runtime/tanstack-query/list-pages";

export const REVIEW_PAGE_SIZE = 10;

export interface PracticeReviewHistoryRequest {
	workspaceSlug: string;
	/** The open group level, if any. */
	groupSlug?: string;
	/** The open practice level. Undefined while no practice is open, which keeps the read idle. */
	practiceSlug?: string;
	/** The developer's practice standings, which name the group of a practice opened on its own. */
	practiceStandings: PracticeStanding[];
	/** How far back the open practice's observations reach; absent for every one. */
	since?: Date;
}

/**
 * The reviews behind the open practice's Observations tab: its group's reviews, page by page. A
 * practice opened on its own, as from a review, reads them through the group its standing names.
 */
export function usePracticeReviewHistory({
	workspaceSlug,
	groupSlug,
	practiceSlug,
	practiceStandings,
	since,
}: PracticeReviewHistoryRequest): ReviewFeedState {
	const practice =
		practiceSlug === undefined
			? undefined
			: practiceStandings.find((candidate) => candidate.slug === practiceSlug);
	const feedGroupSlug = groupSlug ?? practice?.groupSlug ?? undefined;
	const practiceOpen = practiceSlug !== undefined && feedGroupSlug !== undefined;

	const activityOptions = listOwnGroupReviewsInfiniteOptions({
		path: { workspaceSlug, groupSlug: feedGroupSlug ?? "" },
		query: {
			size: REVIEW_PAGE_SIZE,
			// The server narrows the pages, so the window holds across every page, not only the loaded.
			since,
		},
	});
	const activityQuery = useInfiniteQuery({
		...activityOptions,
		...offsetPageParams,
		enabled: practiceOpen,
	});
	useQueryReadRefusal(activityOptions.queryKey, activityQuery.isError, activityQuery.error);
	// With the query idle there is nothing in flight to resolve a skeleton, so the feed is settled
	// and empty rather than pending: the drawer is closed, or the practice belongs to no group.
	const pausedNextPage = usePausedNextPage(activityOptions.queryKey, activityQuery.fetchStatus);
	return practiceOpen ? reviewFeedState(activityQuery, pausedNextPage) : EMPTY_REVIEW_FEED;
}
