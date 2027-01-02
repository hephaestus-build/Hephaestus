import { useQuery } from "@tanstack/react-query";

import { listWorkItemsOptions } from "@/api/@tanstack/react-query.gen";
import { combinePanelStates, type PanelState, queryLoadState } from "@/lib/panel-state";
import {
	ATTENTION,
	type AttentionPart,
	attentionOf,
	type WorkAttentionData,
} from "@/modules/context/queries/work/work-attention";
import type { WorkFilters } from "@/modules/context/queries/work/work-question";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { readPerConnection } from "./read-per-connection";

const SIZE = 10;

export interface WorkAttentionRequest {
	workspaceSlug: string;
	/** The filters in the bar of the page. Without them the work of every tool counts. */
	filters: WorkFilters;
	/** The keys of the connections that the reader sees, in one order. */
	connections: readonly string[];
	enabled: boolean;
}

/** The first work of one part. */
function usePart(
	part: AttentionPart,
	{ workspaceSlug, filters, connections, enabled }: WorkAttentionRequest,
) {
	const options = listWorkItemsOptions({
		path: { workspaceSlug },
		query: { ...filters, ...ATTENTION[part], size: SIZE },
	});
	const read = useQuery({ ...options, queryKeyHashFn: readPerConnection(connections), enabled });
	useQueryReadRefusal(options.queryKey, read.isError, read.error);
	return read;
}

/** The work that waits for the reader, whatever the period of the page is. */
export function useWorkAttention(
	request: WorkAttentionRequest,
): PanelState<{ attention: WorkAttentionData }> {
	const reviews = usePart("reviews", request);
	const teamReviews = usePart("teamReviews", request);
	const returned = usePart("returned", request);
	const approved = usePart("approved", request);
	const state = combinePanelStates([
		queryLoadState(reviews),
		queryLoadState(teamReviews),
		queryLoadState(returned),
		queryLoadState(approved),
	]);
	if (state.status !== "ready") {
		return state;
	}
	if (
		reviews.data === undefined ||
		teamReviews.data === undefined ||
		returned.data === undefined ||
		approved.data === undefined
	) {
		return { status: "loading" };
	}
	return {
		status: "ready",
		attention: attentionOf({
			reviews: reviews.data,
			teamReviews: teamReviews.data,
			returned: returned.data,
			approved: approved.data,
		}),
	};
}
