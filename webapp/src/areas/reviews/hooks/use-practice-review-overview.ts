import { useQuery } from "@tanstack/react-query";

import { getReviewQueueOptions } from "@/api/@tanstack/react-query.gen";
import { QUEUE_POLL_MS, queueActive } from "@/areas/reviews/admin/practice-reviews/review-queue";
import type { ReviewQueueState } from "@/areas/reviews/admin/practice-reviews/ReviewQueueNow";
import { panelState } from "@/lib/panel-state";
import { BACKGROUND_POLL_MS } from "@/runtime/tanstack-query/query-defaults";

export function usePracticeReviewQueue(workspaceSlug: string): ReviewQueueState {
	const query = useQuery({
		...getReviewQueueOptions({ path: { workspaceSlug } }),
		refetchInterval: ({ state: { data } }) =>
			data !== undefined && queueActive(data) ? QUEUE_POLL_MS : BACKGROUND_POLL_MS,
	});
	return panelState(query, (queue) => ({ status: "ready" as const, queue }));
}
