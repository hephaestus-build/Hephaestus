import { Fragment } from "react";

import type { ReviewDetail } from "@/api/types.gen";

import { CountLink } from "@/modules/reviews/history/shared/CountLink";
import { feedbackSlots } from "./feedback-outcomes";

export interface FeedbackCountLinksProps {
	workspaceSlug: string;
	review: Pick<ReviewDetail, "id" | "feedback">;
}

/** The review's feedback by delivery family, each opening the Feedback tab at exactly those. */
export function FeedbackCountLinks({ workspaceSlug, review }: FeedbackCountLinksProps) {
	// An empty scope still names each family's states; the review narrows them to its own feedback.
	const counted = feedbackSlots(review.feedback, {}).filter((slot) => slot.count > 0);
	if (counted.length === 0) {
		return "None available";
	}
	return (
		<span>
			{counted.map((slot, index) => (
				<Fragment key={slot.key}>
					{index > 0 && ", "}
					{slot.target?.list === "feedback" && (
						<CountLink
							workspaceSlug={workspaceSlug}
							def={slot.def}
							text={`${String(slot.count)} ${slot.label}`}
							destination={{
								list: "feedback",
								search: { ...slot.target.search, reviewId: review.id },
							}}
						/>
					)}
				</Fragment>
			))}
		</span>
	);
}
