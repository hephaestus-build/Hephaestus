import {
	type CommentOnlyFeedbackCardEntry,
	type FeedbackTab,
	isCommentOnly,
	type PracticeFeedbackCardEntry,
} from "@/domain/feedback/feedback-card-model";
import { isOpenFeedback } from "@/domain/feedback/feedback-state-defs";
import type { FeedbackCardEntry } from "@/domain/feedback/FeedbackCardList";
import { PracticeFeedbackCard } from "@/domain/feedback/PracticeFeedbackCard";
import type { PracticePageFeedbackCards } from "@/modules/mentoring/conversations/feedback/use-practice-page-feedback";

type Card = PracticeFeedbackCardEntry | CommentOnlyFeedbackCardEntry;

/** When a card was written, or when it closed: the time that orders the cards. */
const shownAt = (card: Card): number =>
	(isCommentOnly(card) ? card.preparedAt : card.timestamp).getTime();

export interface FeedbackCardActions extends Partial<
	Pick<PracticePageFeedbackCards, "ratingProps" | "removalProps">
> {
	onOpenPractice?: (practiceSlug: string) => void;
}

/**
 * The cards of each tab, newest first. A card that shows only its comment on the work waits
 * for nothing, so it stands with the closed ones.
 */
export function feedbackCardEntries(
	cards: readonly Card[],
	actions: FeedbackCardActions,
): Record<FeedbackTab, FeedbackCardEntry[]> {
	const entries: Record<FeedbackTab, FeedbackCardEntry[]> = { open: [], resolved: [] };
	for (const card of [...cards].sort((a, b) => shownAt(b) - shownAt(a))) {
		const tab = !isCommentOnly(card) && isOpenFeedback(card.state) ? "open" : "resolved";
		entries[tab].push({ id: card.feedbackId, card: drawCard(card, actions) });
	}
	return entries;
}

function drawCard(card: Card, { ratingProps, removalProps, onOpenPractice }: FeedbackCardActions) {
	if (isCommentOnly(card)) {
		return <PracticeFeedbackCard card={card} {...removalProps?.(card.feedbackId)} />;
	}
	const { practiceSlug } = card;
	return (
		<PracticeFeedbackCard
			card={card}
			{...ratingProps?.(card.feedbackId)}
			onLearnMore={
				onOpenPractice && practiceSlug !== undefined
					? () => onOpenPractice(practiceSlug)
					: undefined
			}
			onOpenPractice={onOpenPractice}
		/>
	);
}
