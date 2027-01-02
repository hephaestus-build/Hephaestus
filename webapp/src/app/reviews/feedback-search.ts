import { z } from "zod";

import type { ListReviewFeedbackData } from "@/api/types.gen";
import {
	feedbackFilterQuery,
	feedbackFilterShape,
} from "@/modules/mentoring/conversations/feedback/delivery/feedback-filter";
import {
	canonicalDateRange,
	scopeQuery,
	scopeShape,
} from "@/modules/reviews/history/lists/review-search";

/** The Feedback list narrows by the scope of every list of Reviews and by its own filters. */
export const feedbackSearchSchema = z
	.object({ ...scopeShape, ...feedbackFilterShape })
	.transform(canonicalDateRange);

export type FeedbackSearch = z.infer<typeof feedbackSearchSchema>;

export function feedbackQuery(
	search: Partial<FeedbackSearch>,
	size: number,
): NonNullable<ListReviewFeedbackData["query"]> {
	return {
		...scopeQuery(search),
		...feedbackFilterQuery(search),
		size,
		itemId: search.itemId,
		itemKind: search.itemKind,
		sort: search.order,
	};
}
