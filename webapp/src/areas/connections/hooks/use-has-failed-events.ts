import { useQuery } from "@tanstack/react-query";

import { listConsumerDeadLettersOptions } from "@/api/@tanstack/react-query.gen";

/** Whether a workspace has a failed event now. Unknown reads as none: the page itself reports a failed read. */
export function useHasFailedEvents(workspaceSlug: string) {
	const query = useQuery(
		listConsumerDeadLettersOptions({ path: { workspaceSlug }, query: { size: 1 } }),
	);
	return !query.isError && (query.data?.content.length ?? 0) > 0;
}
