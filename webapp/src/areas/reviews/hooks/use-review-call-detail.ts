import { useQuery } from "@tanstack/react-query";
import { useState } from "react";

import { getReviewCallOptions } from "@/api/@tanstack/react-query.gen";
import type { ReviewCall, ReviewCallDetail } from "@/api/types.gen";
import { panelState, type PanelState } from "@/lib/panel-state";
import { inlinePasskey } from "@/runtime/auth/passkey-challenge";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export function useReviewCallDetail(
	path: { workspaceSlug: string; reviewId: string },
	calls: readonly ReviewCall[] | undefined,
) {
	const [selected, select] = useState<string>();
	const { callId, state } = useSelectedReviewCall(path, calls, selected);
	return { selected: callId, onSelect: select, state };
}

export function useSelectedReviewCall(
	path: { workspaceSlug: string; reviewId: string },
	calls: readonly ReviewCall[] | undefined,
	selected: string | undefined,
) {
	const callId = calls?.find((call) => call.id === selected && call.contentState === "KEPT")?.id;
	const options = getReviewCallOptions({
		path: { ...path, callId: callId ?? "" },
		...inlinePasskey,
	});
	const query = useQuery({
		...options,
		enabled: callId !== undefined,
		gcTime: 0,
		staleTime: 0,
		refetchOnMount: "always",
		refetchInterval: 15_000,
		retry: false,
	});
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const state: PanelState<{ call: ReviewCallDetail }> = panelState(query, (call) =>
		query.isFetchedAfterMount && call.id === callId
			? { status: "ready", call }
			: { status: "loading" },
	);
	return { callId, state };
}
