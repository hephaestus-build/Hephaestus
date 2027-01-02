import { useQuery } from "@tanstack/react-query";

import { getReviewFeedbackOptions } from "@/api/@tanstack/react-query.gen";
import { panelState } from "@/lib/panel-state";

import { FeedbackLevel, type FeedbackLevelProps } from "./FeedbackLevel";

/** The sheet of one piece of feedback, read by its own id. */
export function FeedbackLevelContainer({
	workspaceSlug,
	feedbackId,
	...level
}: Pick<FeedbackLevelProps, "nested" | "path"> & { workspaceSlug: string; feedbackId: string }) {
	const query = useQuery(getReviewFeedbackOptions({ path: { workspaceSlug, feedbackId } }));
	return (
		<FeedbackLevel
			{...level}
			feedback={panelState(query, (feedback) => ({ status: "ready" as const, feedback }))}
		/>
	);
}
