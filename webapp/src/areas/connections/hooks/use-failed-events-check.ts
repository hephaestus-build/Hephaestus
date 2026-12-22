import { useQuery } from "@tanstack/react-query";

import { listConsumerDeadLettersOptions } from "@/api/@tanstack/react-query.gen";
import { readRetry } from "@/components/common/panel-state";
import { problemIsRetryable } from "@/lib/problem-detail";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/**
 * Whether a workspace has a failed event, or why that is unknown. A failed read keeps the answer of the
 * last one. A refused read says nothing: the page already reports that the reader has no access.
 */
export function useFailedEventsCheck(workspaceSlug: string) {
	const options = listConsumerDeadLettersOptions({
		path: { workspaceSlug },
		query: { size: 1 },
	});
	const query = useQuery(options);
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const hasFailedEvents = (query.data?.content.length ?? 0) > 0;
	const isUnknown = query.isError && problemIsRetryable(query.error) && !hasFailedEvents;
	return {
		hasFailedEvents,
		failure: isUnknown ? { error: query.error, ...readRetry(query) } : undefined,
	};
}
