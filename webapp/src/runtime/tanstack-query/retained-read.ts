import type { UseQueryResult } from "@tanstack/react-query";

import { type PanelState, queryLoadState, readRetry } from "@/lib/panel-state";
import { problemIsRetryable } from "@/lib/problem-detail";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

export type RetainedReadState = PanelState<{ refreshFailure?: RefreshFailure }>;

/** Keep the last result during a retryable outage. A refusal must hide the previous rows. */
export function retainedRead<T>(query: UseQueryResult<T, unknown>): {
	state: RetainedReadState;
	data: T | undefined;
} {
	if (query.isRefetchError && problemIsRetryable(query.error)) {
		return {
			state: { status: "ready", refreshFailure: { error: query.error, ...readRetry(query) } },
			data: query.data,
		};
	}
	return { state: queryLoadState(query), data: query.isError ? undefined : query.data };
}

/** A failed first read or the failed refresh of a result still on screen. */
export function retainedReadFailure(state: RetainedReadState): RefreshFailure | undefined {
	if (state.status === "error") {
		return state;
	}
	return state.status === "ready" ? state.refreshFailure : undefined;
}
