import { z } from "zod";

import type { ListReviewFeedbackData } from "@/api/types.gen";
import { toolByProvider } from "@/domain/integrations/tools";
import { flag } from "@/lib/search-params";

/** One page of the Feedback list, and the placeholder rows of its first load. */
export const FEEDBACK_PAGE_SIZE = 25;

/** What the address holds of the filters that only feedback has. */
export const feedbackFilterShape = {
	tool: z
		.string()
		.refine((provider) => toolByProvider.has(provider))
		.optional()
		.catch(undefined),
	withdrawn: flag,
};

export type FeedbackFilter = z.infer<z.ZodObject<typeof feedbackFilterShape>>;

export function clearedFeedbackFilter(): FeedbackFilter {
	return { tool: undefined, withdrawn: undefined };
}

export function hasFeedbackFilter(filter: FeedbackFilter): boolean {
	return filter.tool !== undefined || filter.withdrawn !== undefined;
}

export function feedbackFilterQuery({ tool, withdrawn }: Partial<FeedbackFilter>) {
	return { tool, withdrawn } satisfies ListReviewFeedbackData["query"];
}
