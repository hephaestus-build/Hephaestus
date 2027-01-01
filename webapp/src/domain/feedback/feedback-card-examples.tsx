import { isOpenFeedback } from "@/domain/feedback/feedback-state-defs";
import { PracticeFeedbackCard } from "@/domain/feedback/PracticeFeedbackCard";
import { useFeedbackRatings } from "@/stories/feedback-ratings";
import { ALL_FEEDBACK_CARDS } from "@/stories/practice-feedback-cards-story-mock-data";

import type { FeedbackCardEntry } from "./FeedbackCardList";

/** The cards of today's practice page with working answers, as the route builds them for the list. */
export function useExampleCards() {
	const { ratingProps } = useFeedbackRatings();
	const entries = (open: boolean): FeedbackCardEntry[] =>
		ALL_FEEDBACK_CARDS.filter((card) => isOpenFeedback(card.state) === open).map((card) => ({
			id: card.feedbackId,
			card: <PracticeFeedbackCard card={card} {...ratingProps(card.feedbackId)} />,
		}));
	return { open: entries(true), resolved: entries(false) };
}
