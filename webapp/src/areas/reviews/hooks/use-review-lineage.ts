import { skipToken, useQuery } from "@tanstack/react-query";

import { getReviewLineageOptions } from "@/api/@tanstack/react-query.gen";
import type { GetReviewLineageData, ReviewLineage } from "@/api/types.gen";
import { ACTIVE_REVIEW_POLL_MS } from "@/areas/reviews/admin/practice-reviews/review-search";
import { isActiveReview } from "@/components/practice-vocabulary/review-status-defs";
import {
	combineReadFailures,
	keepsLastRead,
	lastReadState,
	type PanelState,
} from "@/lib/panel-state";
import { problemStatusOf } from "@/lib/problem-detail";
import { inlinePasskey } from "@/runtime/auth/passkey-challenge";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";
import { retryQuery } from "@/runtime/tanstack-query/query-defaults";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export type ReviewLineageTarget = GetReviewLineageData["query"];

/** Read lineage independently so its failure cannot hide the record itself. */
export function useReviewLineage(
	workspaceSlug: string,
	target: ReviewLineageTarget | undefined,
	inline = false,
): PanelState<{ lineage: ReviewLineage; refreshFailure?: RefreshFailure }> | undefined {
	const options = getReviewLineageOptions({
		path: { workspaceSlug },
		query: target ?? { kind: "REVIEW" },
		...(inline ? inlinePasskey : {}),
	});
	const query = useQuery({
		...options,
		queryFn: target === undefined ? skipToken : options.queryFn,
		retry: retryQuery,
		refetchInterval: ({ state }) =>
			state.data?.nodes.some(
				(node) => node.review !== null && isActiveReview(node.review.status),
			) === true
				? ACTIVE_REVIEW_POLL_MS
				: false,
	});
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	if (target === undefined || problemStatusOf(query.error) === 404) {
		return undefined;
	}
	return lastReadState(query, (lineage) => ({
		status: "ready" as const,
		lineage,
		...(keepsLastRead(query) && { refreshFailure: combineReadFailures([query]) }),
	}));
}
