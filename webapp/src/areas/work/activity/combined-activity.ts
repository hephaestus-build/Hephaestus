import { combinePanelStates } from "@/lib/panel-state";
import type { MemberWorkLogState } from "./ActivityWorkLog";

/** Each read owns its cursor. Never put rows for two periods under the same dates. */
export function combinedActivity(
	code: MemberWorkLogState | undefined,
	other: MemberWorkLogState | undefined,
): MemberWorkLogState {
	if (!code) {
		return other ?? { status: "loading" };
	}
	if (!other) {
		return code;
	}
	if (code.status !== "ready" || other.status !== "ready") {
		const state = combinePanelStates([code, other]);
		return state.status === "error" ? state : { status: "loading" };
	}
	if (code.stale || other.stale) {
		return { status: "loading" };
	}
	const lists = [code, other];
	const loadMoreError = code.loadMoreError ?? other.loadMoreError;
	const refresh = combinePanelStates(
		lists.flatMap(({ refreshFailure }) =>
			refreshFailure ? [{ status: "error" as const, ...refreshFailure }] : [],
		),
	);
	return {
		...code,
		sourceItems: other.sourceItems,
		syncing: code.syncing === true || other.syncing === true,
		hasMore: code.hasMore || other.hasMore,
		isLoadingMore: code.isLoadingMore || other.isLoadingMore,
		isRefreshing: code.isRefreshing === true || other.isRefreshing === true,
		refreshFailure: refresh.status === "error" ? refresh : undefined,
		loadMoreError,
		onLoadMore: () => {
			for (const list of lists) {
				if (list.hasMore && (loadMoreError === undefined || list.loadMoreError !== undefined)) {
					list.onLoadMore();
				}
			}
		},
	};
}
