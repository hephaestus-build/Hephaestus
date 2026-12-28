import type { Query } from "@tanstack/react-query";

import { ACTIVE_REVIEW_POLL_MS } from "@/areas/reviews/admin/practice-reviews/review-search";
import { problemIsRetryable } from "@/lib/problem-detail";
import { BACKGROUND_POLL_MS } from "@/runtime/tanstack-query/query-defaults";

/**
 * How often an open page reads its reviews again: often while one is active, then every `idle`. A refusal ends it,
 * because a read that starts again clears the error, and the page would leave its not-found view meanwhile.
 */
export function reviewRefetchInterval<TData>(
	isActive: (data: TData) => boolean,
	idle: number | false = BACKGROUND_POLL_MS,
) {
	return <TQueryData extends TData>({
		state: { data, error },
	}: Pick<Query<TQueryData, unknown>, "state">): number | false => {
		if (error !== null && !problemIsRetryable(error)) {
			return false;
		}
		return data !== undefined && isActive(data) ? ACTIVE_REVIEW_POLL_MS : idle;
	};
}
