import { z } from "zod";

import type { FeedbackLocation, ListReviewFeedbackData } from "@/api/types.gen";
import {
	reasonsInFamilies,
	WITHHOLDING_FAMILY_DEFS,
} from "@/areas/reviews/vocabulary/withholding-defs";
import { statusValues } from "@/components/patterns/status/status-def";
import { DELIVERY_STATE_DEFS } from "@/domain/feedback/delivery-state-defs";
import { REVIEW_FEEDBACK_DESTINATION_DEFS } from "@/domain/feedback/feedback-destination-defs";
import { enumValues, flag } from "@/lib/search-params";

/** One page of the Feedback list, and the placeholder rows of its first load. */
export const FEEDBACK_PAGE_SIZE = 25;

// Search validation runs at startup. Importing the rendered labels here loads every citation view.
const feedbackLocations = [
	"GITHUB",
	"GITLAB",
	"OTHER_WORK",
	"CONVERSATION",
	"PRACTICE_PAGES",
] as const satisfies readonly FeedbackLocation[];

/** What the address holds of the filters that only feedback has: its delivery, its place, and why it was withheld. */
export const feedbackFilterShape = {
	state: enumValues(statusValues(DELIVERY_STATE_DEFS)),
	destination: enumValues(statusValues(REVIEW_FEEDBACK_DESTINATION_DEFS)),
	withheldFamily: enumValues(statusValues(WITHHOLDING_FAMILY_DEFS)),
	location: z.enum(feedbackLocations).optional().catch(undefined),
	withdrawn: flag,
	partlyDelivered: flag,
};

export type FeedbackFilter = z.infer<z.ZodObject<typeof feedbackFilterShape>>;

export function clearedFeedbackFilter(): FeedbackFilter {
	return {
		state: undefined,
		destination: undefined,
		withheldFamily: undefined,
		location: undefined,
		withdrawn: undefined,
		partlyDelivered: undefined,
	};
}

export function hasFeedbackFilter(filter: FeedbackFilter): boolean {
	return (
		(filter.state?.length ?? 0) > 0 ||
		(filter.destination?.length ?? 0) > 0 ||
		(filter.withheldFamily?.length ?? 0) > 0 ||
		filter.location !== undefined ||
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
		location: filter.location,
		withdrawn: filter.withdrawn,
		partlyDelivered: filter.partlyDelivered,
	} satisfies ListReviewFeedbackData["query"];
}
