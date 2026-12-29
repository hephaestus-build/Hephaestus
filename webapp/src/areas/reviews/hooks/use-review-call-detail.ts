import { useQuery, type QueryKey, type UseQueryOptions } from "@tanstack/react-query";
import { useState } from "react";

import { getMyReviewCallOptions, getReviewCallOptions } from "@/api/@tanstack/react-query.gen";
import type { ProblemDetail, ReviewCall, ReviewCallDetail } from "@/api/types.gen";
import { panelState, type PanelState } from "@/lib/panel-state";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const CALL_REFRESH_MS = 15_000;

export function useReviewCallDetail(
	path: { workspaceSlug: string; reviewId: string },
	calls: readonly ReviewCall[] | undefined,
) {
	return useCallDetail(calls, (callId) => getReviewCallOptions({ path: { ...path, callId } }));
}

export function useMyReviewCallDetail(
	{ itemId, ...path }: { workspaceSlug: string; reviewId: string; itemId: string },
	calls: readonly ReviewCall[] | undefined,
) {
	return useCallDetail(calls, (callId) =>
		getMyReviewCallOptions({ path: { ...path, callId }, query: { itemId } }),
	);
}

function useCallDetail<TKey extends QueryKey>(
	calls: readonly ReviewCall[] | undefined,
	optionsFor: (
		callId: string,
	) => UseQueryOptions<ReviewCallDetail, ProblemDetail, ReviewCallDetail, TKey>,
) {
	const [selected, select] = useState<string>();
	const callId = calls?.find((call) => call.id === selected && call.contentState === "KEPT")?.id;
	const options = optionsFor(callId ?? "");
	const query = useQuery({
		...options,
		enabled: callId !== undefined,
		gcTime: 0,
		staleTime: 0,
		refetchOnMount: "always",
		refetchInterval: CALL_REFRESH_MS,
		retry: false,
	});
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const state: PanelState<{ call: ReviewCallDetail }> = panelState(query, (call) =>
		query.isFetchedAfterMount && call.id === callId
			? { status: "ready", call }
			: { status: "loading" },
	);
	return { selected: callId, onSelect: select, state };
}
