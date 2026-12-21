import type { OwnFeedbackRef, ProfileReview, ResultList, ReviewRef } from "@/api/types.gen";
import type { PanelState } from "@/components/common/panel-state";
import { hasText } from "@/lib/text";
import {
	type InfiniteQueryLike,
	infiniteListState,
	type MorePages,
} from "@/runtime/tanstack-query/infinite-list";
import { pageContents } from "@/runtime/tanstack-query/list-pages";

/**
 * What a review's card draws: when the review was and of which work, its observations about the
 * reader and the reader's feedback from it. A listed review carries more; an observation read on its
 * own carries only this.
 */
export interface ReviewEntry {
	review: Pick<ReviewRef, "id" | "createdAt" | "item">;
	results: ResultList[];
	feedback: OwnFeedbackRef[];
}

export type ReviewFeedState = PanelState<{ reviews: ProfileReview[] } & MorePages>;

export const EMPTY_REVIEW_FEED = {
	status: "ready",
	reviews: [],
	hasMore: false,
	isLoadingMore: false,
	onLoadMore: () => undefined,
} satisfies ReviewFeedState;

export function reviewFeedState(
	query: InfiniteQueryLike<{ content?: ProfileReview[] }>,
	pausedNextPage: boolean,
): ReviewFeedState {
	return infiniteListState(
		query,
		(pages) => ({
			reviews: pageContents(pages),
		}),
		pausedNextPage,
	);
}

export function resultSummary({
	summary,
	practiceName,
}: {
	summary?: string | null;
	practiceName: string;
}) {
	const trimmed = summary?.trim();
	return hasText(trimmed) ? trimmed : practiceName;
}
