import { fn } from "storybook/test";

import {
	FeedbackFromHephaestus,
	type FeedbackFromHephaestusProps,
} from "@/areas/profile/overview/FeedbackFromHephaestus";
import { useExampleCards } from "@/domain/feedback/feedback-card-examples";

const section = {
	tab: "open",
	onTabChange: fn(),
	cards: { open: [], resolved: [] },
	state: { status: "ready" },
} satisfies FeedbackFromHephaestusProps;

/**
 * The first section of the Profile as its route builds it. The page takes it as a node, because the
 * cards belong to Mentoring and the page does not.
 */
export function ProfileFeedback() {
	return <FeedbackFromHephaestus {...section} cards={useExampleCards()} />;
}

/** The same section before the first card. */
export const noProfileFeedback = <FeedbackFromHephaestus {...section} />;
