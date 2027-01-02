import { z } from "zod";

import type { ListReviewFeedbackData } from "@/api/types.gen";
import { statusValues } from "@/components/patterns/status/status-def";
import { REVIEW_FEEDBACK_DESTINATION_DEFS } from "@/domain/feedback/feedback-destination-defs";
import { toolByProvider } from "@/domain/integrations/tools";
import { enumValues, flag } from "@/lib/search-params";
import { DELIVERY_STATE_DEFS } from "@/modules/mentoring/conversations/delivery-state-defs";
import {
	reasonsInFamilies,
	WITHHOLDING_FAMILY_DEFS,
} from "@/modules/mentoring/conversations/feedback/delivery/withholding-defs";

/** One page of the Feedback list, and the placeholder rows of its first load. */
export const FEEDBACK_PAGE_SIZE = 25;

/** What the address holds of the filters that only feedback has: its delivery, its place, and why it was withheld. */
export const feedbackFilterShape = {
	state: enumValues(statusValues(DELIVERY_STATE_DEFS)),
	destination: enumValues(statusValues(REVIEW_FEEDBACK_DESTINATION_DEFS)),
	withheldFamily: enumValues(statusValues(WITHHOLDING_FAMILY_DEFS)),
	tool: z
		.string()
		.refine((provider) => toolByProvider.has(provider))
		.optional()
		.catch(undefined),
	withdrawn: flag,
	partlyDelivered: flag,
};

export type FeedbackFilter = z.infer<z.ZodObject<typeof feedbackFilterShape>>;

export function clearedFeedbackFilter(): FeedbackFilter {
	return {
		state: undefined,
		destination: undefined,
		withheldFamily: undefined,
		tool: undefined,
		withdrawn: undefined,
		partlyDelivered: undefined,
	};
}

export function hasFeedbackFilter(filter: FeedbackFilter): boolean {
	return (
		(filter.state?.length ?? 0) > 0 ||
		(filter.destination?.length ?? 0) > 0 ||
		(filter.withheldFamily?.length ?? 0) > 0 ||
		filter.tool !== undefined ||
		filter.withdrawn !== undefined ||
		filter.partlyDelivered !== undefined
	);
}

export function feedbackFilterQuery(filter: Partial<FeedbackFilter>) {
	return {
		state: filter.state,
		destination: filter.destination,
		stopReason:
			filter.withheldFamily !== undefined && filter.withheldFamily.length > 0
				? reasonsInFamilies(filter.withheldFamily)
				: undefined,
		tool: filter.tool,
		withdrawn: filter.withdrawn,
		partlyDelivered: filter.partlyDelivered,
	} satisfies ListReviewFeedbackData["query"];
}
