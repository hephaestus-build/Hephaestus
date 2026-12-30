import { MessageSquareQuoteIcon, UserRoundIcon } from "lucide-react";

import type { ReviewFeedback } from "@/api/types.gen";
import { ConversationIcon } from "@/components/icons/concept-icons";

import type { StatusDefs } from "@/components/patterns/status/status-def";

export type FeedbackDestination = ReviewFeedback["destination"];

export const FEEDBACK_DESTINATION_DEFS = {
	ON_WORK: {
		label: "On the work",
		icon: MessageSquareQuoteIcon,
		badgeVariant: "outline",
		description: "Posted on the pull request or merge request that the feedback is about.",
	},
	CONVERSATION: {
		label: "In conversation",
		icon: ConversationIcon,
		badgeVariant: "outline",
		description:
			"Held back until the developer’s next conversation with Hephaestus, then raised there.",
	},
	PRACTICE_PAGE: {
		label: "On the practice page",
		icon: UserRoundIcon,
		badgeVariant: "outline",
		description:
			"Shown only on the developer’s own practice pages, which is also what delivers it.",
	},
} satisfies StatusDefs<string>;

/** The destinations that Practice reviews list. */
export const REVIEW_FEEDBACK_DESTINATION_DEFS = {
	ON_WORK: FEEDBACK_DESTINATION_DEFS.ON_WORK,
	PRACTICE_PAGE: FEEDBACK_DESTINATION_DEFS.PRACTICE_PAGE,
};
