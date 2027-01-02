import { MessageSquareTextIcon } from "lucide-react";

import { overviewFeedbackSlots } from "@/modules/mentoring/conversations/feedback/delivery/feedback-outcomes";
import type { StageDef } from "@/modules/reviews/history/pipeline-stages";
import { slotsTotal } from "@/modules/reviews/history/review-outcomes";

/** The feedback of the reviews, as a tile beside the other stages draws it. */
export const FEEDBACK_STAGE: StageDef = {
	key: "feedback",
	title: "Feedback",
	legend: "Feedback by delivery",
	icon: MessageSquareTextIcon,
	noun: (count) => (count === 1 ? "piece of feedback" : "pieces of feedback"),
	perBucket: (bucket) => bucket.feedback,
	total: ({ feedback }) => feedback && slotsTotal(overviewFeedbackSlots(feedback)),
	slots: ({ feedback }, scope) => (feedback ? overviewFeedbackSlots(feedback, scope) : []),
};
