import type { ReviewFeedback, ItemRef } from "@/api/types.gen";
import { GitHubIcon, GitLabIcon } from "@/components/icons/brand";
import type { StatusDefs } from "@/components/patterns/status/status-def";
import { itemName } from "@/lib/item-kinds";

import {
	FEEDBACK_DESTINATION_DEFS,
	REVIEW_FEEDBACK_DESTINATION_DEFS,
} from "@/components/practice-vocabulary/feedback-destination-defs";

export type FeedbackLocation = ReviewFeedback["location"];

export const FEEDBACK_LOCATION_DEFS: StatusDefs<FeedbackLocation> = {
	GITHUB: {
		label: "On GitHub",
		icon: GitHubIcon,
		badgeVariant: "outline",
		description: "Posted as a comment on the pull request or issue at GitHub.",
	},
	GITLAB: {
		label: "On GitLab",
		icon: GitLabIcon,
		badgeVariant: "outline",
		description: "Posted as a comment on the merge request or issue at GitLab.",
	},
	OTHER_WORK: {
		// The destination's own word and mark, so the Destination filter and the destination tag agree.
		label: FEEDBACK_DESTINATION_DEFS.ON_WORK.label,
		icon: FEEDBACK_DESTINATION_DEFS.ON_WORK.icon,
		badgeVariant: "outline",
		description:
			"Posted on the work the feedback is about, at a provider the record does not name as GitHub or GitLab.",
	},
	CONVERSATION: {
		// The destination's own word and mark, so the Destination filter and the destination tag agree.
		label: FEEDBACK_DESTINATION_DEFS.CONVERSATION.label,
		icon: FEEDBACK_DESTINATION_DEFS.CONVERSATION.icon,
		badgeVariant: "outline",
		description:
			"For the developer’s conversation with Hephaestus. The review does not say whether it was raised in the app or in Slack.",
	},
	PRACTICE_PAGES: {
		// The destination's own word and mark, so the Destination filter and the destination tag agree.
		label: REVIEW_FEEDBACK_DESTINATION_DEFS.PRACTICE_PAGE.label,
		icon: FEEDBACK_DESTINATION_DEFS.PRACTICE_PAGE.icon,
		badgeVariant: "outline",
		description: "A card on the developer’s own practice pages, which only they can read.",
	},
};

/**
 * The location in words, where a reader asks where one piece of feedback went: "Comment on GitHub
 * pull request #12", "For their conversation with Hephaestus", "Private card in Hephaestus". The work's
 * own noun comes from the provider, so a GitLab one reads "merge request !425".
 */
export function feedbackLocationSentence(
	location: FeedbackLocation,
	item: Pick<ItemRef, "kind" | "provider" | "label"> | null,
): string {
	const work = item === null ? undefined : itemName(item);
	switch (location) {
		case "GITHUB":
		case "GITLAB": {
			const provider = location === "GITHUB" ? "GitHub" : "GitLab";
			return work === undefined
				? `Comment on ${provider}`
				: `Comment on ${provider} ${lowerFirst(work)}`;
		}
		case "OTHER_WORK": {
			return work === undefined ? "Comment on the work" : `Comment on ${lowerFirst(work)}`;
		}
		case "CONVERSATION": {
			return "For their conversation with Hephaestus";
		}
		case "PRACTICE_PAGES": {
			return "Private card in Hephaestus";
		}
	}
}

/** "Pull request #12" reads "pull request #12" mid-sentence; a label after the noun keeps its case. */
function lowerFirst(value: string): string {
	return value.charAt(0).toLowerCase() + value.slice(1);
}
