import { skipToken, useQuery } from "@tanstack/react-query";

import { getReviewFeedbackOptions } from "@/api/@tanstack/react-query.gen";
import type { ReviewFeedbackDetail } from "@/api/types.gen";
import { type PanelState, panelState } from "@/lib/panel-state";

/** One piece of feedback as a workspace admin reads it. Reads nothing without an id. */
export function useWorkspaceFeedback(
	workspaceSlug: string,
	feedbackId: string | undefined,
): PanelState<{ feedback: ReviewFeedbackDetail }> {
	const options = getReviewFeedbackOptions({
		path: { workspaceSlug, feedbackId: feedbackId ?? "" },
	});
	const query = useQuery({
		...options,
		queryFn: feedbackId === undefined ? skipToken : options.queryFn,
	});
	return panelState(query, (feedback) => ({ status: "ready" as const, feedback }));
}
