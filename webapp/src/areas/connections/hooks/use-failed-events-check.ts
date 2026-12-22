import { useQuery } from "@tanstack/react-query";

import { listConsumerDeadLettersOptions } from "@/api/@tanstack/react-query.gen";
import { readRetry } from "@/components/common/panel-state";
import { problemIsRetryable } from "@/lib/problem-detail";

/**
 * Whether a workspace has a failed event, or why that is unknown. A failed read keeps the answer of the
 * last one. A refused read says nothing: the page already reports that the reader has no access.
 */
export function useFailedEventsCheck(workspaceSlug: string) {
	const query = useQuery(
		listConsumerDeadLettersOptions({ path: { workspaceSlug }, query: { size: 1 } }),
	);
	const unanswered = query.isError && problemIsRetryable(query.error);
	const hasFailedEvents = (!query.isError || unanswered) && (query.data?.content.length ?? 0) > 0;
	return {
		hasFailedEvents,
		failure:
			unanswered && !hasFailedEvents ? { error: query.error, ...readRetry(query) } : undefined,
	};
}
