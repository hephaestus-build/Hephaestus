import type { ReviewDetail } from "@/api/types.gen";

import { CountLink } from "@/modules/reviews/history/shared/CountLink";

import { FEEDBACK_DELIVERY_DEFS } from "./feedback-delivery-defs";

export interface FeedbackCountLinksProps {
	workspaceSlug: string;
	review: Pick<ReviewDetail, "id" | "feedback">;
}

/** The review's feedback on the work, which opens the Feedback tab at exactly that feedback. */
export function FeedbackCountLinks({ workspaceSlug, review }: FeedbackCountLinksProps) {
	const { delivered } = review.feedback;
	if (delivered === 0) {
		return "None on the work";
	}
	return (
		<CountLink
			workspaceSlug={workspaceSlug}
			def={FEEDBACK_DELIVERY_DEFS.DELIVERED}
			text={`${delivered} delivered`}
			destination={{ list: "feedback", search: { reviewId: review.id } }}
		/>
	);
}
