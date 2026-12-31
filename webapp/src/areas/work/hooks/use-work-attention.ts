import { useQuery } from "@tanstack/react-query";

import { listWorkItemsOptions } from "@/api/@tanstack/react-query.gen";
import { ATTENTION, attentionOf, type WorkAttentionData } from "@/areas/work/work-attention";
import { combinePanelStates, type PanelState, queryLoadState } from "@/lib/panel-state";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { readPerConnection } from "./read-per-connection";

const SIZE = 10;

export interface WorkAttentionRequest {
	workspaceSlug: string;
	/** The tools of the page. Without them the work of every tool counts. */
	tool: string[] | undefined;
	/** The keys of the connections that the reader sees, in one order. */
	connections: readonly string[];
	enabled: boolean;
}

/** The work that waits for the reader, whatever the period of the page is. */
export function useWorkAttention({
	workspaceSlug,
	tool,
	connections,
	enabled,
}: WorkAttentionRequest): PanelState<{ attention: WorkAttentionData }> {
	const path = { workspaceSlug };
	const queryKeyHashFn = readPerConnection(connections);
	const reviewsOptions = listWorkItemsOptions({
		path,
		query: { ...ATTENTION.reviews, tool, size: SIZE },
	});
	const reviews = useQuery({ ...reviewsOptions, queryKeyHashFn, enabled });
	useQueryReadRefusal(reviewsOptions.queryKey, reviews.isError, reviews.error);
	const returnedOptions = listWorkItemsOptions({
		path,
		query: { ...ATTENTION.returned, tool, size: SIZE },
	});
	const returned = useQuery({ ...returnedOptions, queryKeyHashFn, enabled });
	useQueryReadRefusal(returnedOptions.queryKey, returned.isError, returned.error);
	const state = combinePanelStates([queryLoadState(reviews), queryLoadState(returned)]);
	if (state.status !== "ready") {
		return state;
	}
	if (reviews.data === undefined || returned.data === undefined) {
		return { status: "loading" };
	}
	return {
		status: "ready",
		attention: attentionOf({ reviews: reviews.data, returned: returned.data }),
	};
}
