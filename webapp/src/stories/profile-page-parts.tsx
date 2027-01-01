import { fn } from "storybook/test";

import { Stateful } from "@/stories/stateful";

import {
	FeedbackFromHephaestus,
	type FeedbackFromHephaestusProps,
	type ProfileFeedbackTab,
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
	const cards = useExampleCards();
	return (
		<Stateful<ProfileFeedbackTab> initial="open">
			{(tab, setTab) => (
				<FeedbackFromHephaestus {...section} cards={cards} tab={tab} onTabChange={setTab} />
			)}
		</Stateful>
	);
}

/** The same section before the first card. */
export const noProfileFeedback = <FeedbackFromHephaestus {...section} />;
