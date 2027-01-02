import { useQuery } from "@tanstack/react-query";

import { listMyReviewsOptions } from "@/api/@tanstack/react-query.gen";
import type { CursorPageDtoMyReview } from "@/api/types.gen";
import { isActiveReview } from "@/domain/reviews/review-status-defs";
import { useInvalidateOnSettle } from "@/lib/hooks/use-invalidate-on-settle";
import { reviewRefetchInterval } from "@/modules/reviews/review/shared/review-refetch-interval";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

const PAGE_SIZE = 20;

/** One page of the reviews that the reader follows, from `cursor` on. */
export function useMyReviews(workspaceSlug: string, cursor: string | undefined) {
	const options = myReviewsOptions(workspaceSlug, cursor);
	const query = useQuery({
		...options,
		refetchInterval: reviewRefetchInterval(({ content }: CursorPageDtoMyReview) =>
			content.some(({ status }) => isActiveReview(status)),
		),
	});
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	return query;
}

/** Reads the same page again when the open review ends, so that its row shows the end too. */
export function useMyReviewsOnSettle(
	workspaceSlug: string,
	cursor: string | undefined,
	reviewId: string | undefined,
	active: boolean,
) {
	useInvalidateOnSettle(reviewId, active, [myReviewsOptions(workspaceSlug, cursor).queryKey]);
}

function myReviewsOptions(workspaceSlug: string, cursor: string | undefined) {
	return listMyReviewsOptions({ path: { workspaceSlug }, query: { cursor, size: PAGE_SIZE } });
}
