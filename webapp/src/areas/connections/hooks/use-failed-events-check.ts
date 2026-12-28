import { useQuery } from "@tanstack/react-query";
import { syncPollInterval } from "@/areas/connections/lib/sync-poll";

import { listFailedEventsOptions } from "@/api/@tanstack/react-query.gen";
import { readRetry } from "@/lib/panel-state";
import { problemIsRetryable } from "@/lib/problem-detail";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/**
 * The provider of the first failed event, or why that is unknown. A failed read keeps the answer of the
 * last one. A refused read says nothing: the page already reports that the reader has no access.
 */
export function useFailedEventsCheck(workspaceSlug: string) {
	const options = listFailedEventsOptions({
		path: { workspaceSlug },
		query: { size: 1 },
	});
	const query = useQuery({ ...options, refetchInterval: syncPollInterval(false) });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const failedProvider = query.data?.content[0]?.provider;
	const isUnknown =
		query.isError && problemIsRetryable(query.error) && failedProvider === undefined;
	return {
		failedProvider,
		failure: isUnknown ? { error: query.error, ...readRetry(query) } : undefined,
	};
}
