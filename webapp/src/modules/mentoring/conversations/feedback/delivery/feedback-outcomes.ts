import type { ReviewOverviewFeedbackCounts } from "@/api/types.gen";
import { shownFigure } from "@/lib/small-counts";
import {
	type OutcomeScope,
	type OutcomeSlot,
	scopeSearch,
} from "@/modules/reviews/history/shared/review-list-target";

import { FEEDBACK_DELIVERY_DEFS } from "./feedback-delivery-defs";

/** The feedback that reached the work. The count opens the Feedback list over the same scope. */
export function feedbackSlots(
	{ delivered }: ReviewOverviewFeedbackCounts,
	scope?: OutcomeScope,
): OutcomeSlot[] {
	const def = FEEDBACK_DELIVERY_DEFS.DELIVERED;
	return [
		{
			key: "DELIVERED",
			def,
			label: def.label.toLowerCase(),
			...shownFigure(delivered),
			target: scope && { list: "feedback", search: scopeSearch(scope) },
		},
	];
}
