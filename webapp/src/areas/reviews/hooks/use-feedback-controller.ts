import { useQuery } from "@tanstack/react-query";

import { getReviewFeedbackOptions } from "@/api/@tanstack/react-query.gen";
import { panelState } from "@/lib/panel-state";

export function useFeedbackController(workspaceSlug: string, feedbackId: string) {
	const query = useQuery(getReviewFeedbackOptions({ path: { workspaceSlug, feedbackId } }));
	return {
		feedback: panelState(query, (feedback) => ({ status: "ready" as const, feedback })),
	};
}
