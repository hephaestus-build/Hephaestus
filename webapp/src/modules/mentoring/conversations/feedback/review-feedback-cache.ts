import { listReviewFeedbackInfiniteOptions } from "@/api/@tanstack/react-query.gen";
import type { ListReviewFeedbackData } from "@/api/types.gen";

/** Every feedback that Hephaestus sent or held back in a workspace, for its admins. */
export function reviewFeedbackPages(workspaceSlug: string, query: ListReviewFeedbackData["query"]) {
	return listReviewFeedbackInfiniteOptions({ path: { workspaceSlug }, query });
}
