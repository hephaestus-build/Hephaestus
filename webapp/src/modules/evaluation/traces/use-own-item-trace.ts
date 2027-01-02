import { type Query, useQuery } from "@tanstack/react-query";

import { getOwnItemEvaluationTraceOptions } from "@/api/@tanstack/react-query.gen";
import type { FollowedItemTrace } from "@/api/types.gen";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** What happened to one item in one review that the reader follows. */
export function useOwnItemTrace(
	workspaceSlug: string,
	{ itemId = "", reviewId = "" }: { itemId?: string; reviewId?: string },
	{
		enabled,
		refetchInterval,
	}: {
		enabled: boolean;
		refetchInterval: (query: Pick<Query<FollowedItemTrace, unknown>, "state">) => number | false;
	},
) {
	const options = getOwnItemEvaluationTraceOptions({
		path: { workspaceSlug, itemId },
		query: { reviewId },
	});
	const query = useQuery({ ...options, enabled, staleTime: 0, gcTime: 0, refetchInterval });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	return query;
}
