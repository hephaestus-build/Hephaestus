import type { ReactNode } from "react";

import {
	type CopyOnlyFeedbackCardEntry,
	type FeedbackTab,
	isCopyOnly,
	type PracticeFeedbackCardEntry,
} from "@/domain/feedback/feedback-card-model";
import { isOpenFeedback } from "@/domain/feedback/feedback-state-defs";
import type { FeedbackCardEntry } from "@/domain/feedback/FeedbackCardList";
import { PracticeFeedbackCard } from "@/domain/feedback/PracticeFeedbackCard";
import type { PracticePageFeedbackCards } from "@/modules/mentoring/conversations/feedback/use-practice-page-feedback";

type Card = PracticeFeedbackCardEntry | CopyOnlyFeedbackCardEntry;

/** When a card was written, or when it closed: the time that orders the cards. */
const shownAt = (card: Card): number =>
	(isCopyOnly(card) ? card.preparedAt : card.timestamp).getTime();

export interface FeedbackCardActions extends Partial<
	Pick<PracticePageFeedbackCards, "ratingProps" | "removalProps">
> {
	/**
	 * The copy of one card on the work. Only the owner of the feedback reads it. `copyOnly` is set for a
	 * card that shows nothing else, whose copy then says nothing of the page keeping the feedback.
	 */
	renderCopy?: (feedbackId: string, copyOnly?: boolean) => ReactNode;
	onOpenPractice?: (practiceSlug: string) => void;
}

/**
 * The cards of each tab, newest first. A withdrawn card, and one that shows only its copy on the work,
 * waits for nothing, so both stand with the closed ones.
 */
export function feedbackCardEntries(
	cards: readonly Card[],
	actions: FeedbackCardActions,
): Record<FeedbackTab, FeedbackCardEntry[]> {
	const entries: Record<FeedbackTab, FeedbackCardEntry[]> = { open: [], resolved: [] };
	for (const card of [...cards].sort((a, b) => shownAt(b) - shownAt(a))) {
		const tab = !isCopyOnly(card) && isOpenFeedback(card.state) ? "open" : "resolved";
		entries[tab].push({ id: card.feedbackId, card: drawCard(card, actions) });
	}
	return entries;
}

function drawCard(
	card: Card,
	{ ratingProps, removalProps, renderCopy, onOpenPractice }: FeedbackCardActions,
) {
	if (isCopyOnly(card)) {
		return (
			<PracticeFeedbackCard
				card={card}
				{...removalProps?.(card.feedbackId)}
				copy={renderCopy?.(card.feedbackId, true)}
			/>
		);
	}
	const { practiceSlug } = card;
	return (
		<PracticeFeedbackCard
			card={card}
			{...ratingProps?.(card.feedbackId)}
			copy={renderCopy?.(card.feedbackId)}
			onLearnMore={
				onOpenPractice && practiceSlug !== undefined
					? () => onOpenPractice(practiceSlug)
					: undefined
			}
			onOpenPractice={onOpenPractice}
		/>
	);
}
