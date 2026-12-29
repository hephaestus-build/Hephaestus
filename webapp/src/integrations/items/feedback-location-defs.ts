import type { ReviewFeedback, ItemRef } from "@/api/types.gen";
import type { StatusDefs } from "@/components/patterns/status/status-def";
import { providerGrammar } from "@/integrations/items/grammar";
import { mention, sentence } from "@/integrations/items/sentence";
import { isVisibleReference } from "@/lib/item-reference";

import { FEEDBACK_DESTINATION_DEFS } from "@/components/practice-vocabulary/feedback-destination-defs";

export type FeedbackLocation = ReviewFeedback["location"];

export function onWorkLocation(item?: ItemRef): FeedbackLocation {
	const provider =
		item && isVisibleReference(item.reference) ? item.reference.origin.provider : undefined;
	return provider === "GITHUB" || provider === "GITLAB" ? provider : "OTHER_WORK";
}

const grammar = providerGrammar({ kinds: [] });
function workLocation(provider: "GITHUB" | "GITLAB") {
	const { name, mark } = grammar.source({ provider });
	return {
		label: `On ${name}`,
		icon: mark ?? FEEDBACK_DESTINATION_DEFS.ON_WORK.icon,
		badgeVariant: "outline",
		description: `A comment on the work at ${name}.`,
	} as const;
}

export const FEEDBACK_LOCATION_DEFS: StatusDefs<FeedbackLocation> = {
	GITHUB: workLocation("GITHUB"),
	GITLAB: workLocation("GITLAB"),
	OTHER_WORK: {
		// The destination's own word and mark, so the Destination filter and the destination tag agree.
		label: FEEDBACK_DESTINATION_DEFS.ON_WORK.label,
		icon: FEEDBACK_DESTINATION_DEFS.ON_WORK.icon,
		badgeVariant: "outline",
		description: "A comment on the work the feedback is about.",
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
		label: FEEDBACK_DESTINATION_DEFS.PRACTICE_PAGE.label,
		icon: FEEDBACK_DESTINATION_DEFS.PRACTICE_PAGE.icon,
		badgeVariant: "outline",
		description: "A card on the developer’s own practice pages, which only they can read.",
	},
};

/** A receipt can name a destination even when the work is unavailable. */
export function feedbackLocationSentence(location: FeedbackLocation, item: ItemRef | null) {
	switch (location) {
		case "GITHUB":
		case "GITLAB":
		case "OTHER_WORK": {
			const work = item?.reference;
			if (
				work &&
				isVisibleReference(work) &&
				(location === "OTHER_WORK" || work.origin.provider === location)
			) {
				return sentence("Comment on", work.noun.one, mention(work, "placed"));
			}
			return sentence(
				location === "OTHER_WORK"
					? "Comment on the work"
					: `Comment on ${grammar.source({ provider: location }).name}`,
			);
		}
		case "CONVERSATION": {
			return sentence("For their conversation with Hephaestus");
		}
		case "PRACTICE_PAGES": {
			return sentence("Card on their practice pages");
		}
		default: {
			return sentence("Unknown destination");
		}
	}
}
