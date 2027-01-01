import { ChevronDownIcon, EyeIcon } from "lucide-react";
import { type ReactNode, useRef, useState } from "react";

import { Button } from "@/components/ui/button";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import { countOf } from "@/lib/text";

/** One feedback card, as the route built it. */
export interface FeedbackCardEntry {
	id: string;
	card: ReactNode;
}

/** Who reads an answer to feedback. "New" matters: earlier answers stay closed to admins. */
export const ADMINS_CAN_READ_ANSWERS =
	"Your workspace admins can read your new answers to feedback.";

export interface FeedbackCardListProps {
	/** What the list holds, for a reader who cannot see it: "Open feedback". */
	label: string;
	/** Newest first. */
	cards: readonly FeedbackCardEntry[];
	/**
	 * How many cards show before the reader asks for the rest, on a page that has more sections
	 * below the list. Without it, every card shows.
	 */
	foldAfter?: number;
}

/**
 * Feedback cards under the sentence that says who reads an answer. "Helpful" and "Addressed" save
 * with one press and without a form. Thus the sentence stands above the first card, in view before
 * that press, and not in a tooltip. It is part of the list, so a page that shows cards through this
 * list cannot leave it out. Without a card there is no answer to give, and the list shows nothing.
 */
export function FeedbackCardList({ label, cards, foldAfter }: FeedbackCardListProps) {
	const [showsAll, setShowsAll] = useState(false);
	const firstOfTheRest = useRef<HTMLLIElement>(null);
	const showAllRef = useFocusOnLeave(firstOfTheRest);
	if (cards.length === 0) {
		return null;
	}
	const shown = foldAfter === undefined || showsAll ? cards.length : foldAfter;
	return (
		<div className="flex flex-col gap-4">
			<p className="flex items-start gap-1.5 text-sm text-muted-foreground">
				<EyeIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
				{ADMINS_CAN_READ_ANSWERS}
			</p>
			{/* Room between the cards, so that the edge of each card parts it from the next. */}
			<ul aria-label={label} className="flex flex-col gap-6">
				{cards.slice(0, shown).map(({ id, card }, index) => (
					<li
						key={id}
						// The place for focus when the button that showed the rest has gone.
						ref={index === foldAfter ? firstOfTheRest : undefined}
						tabIndex={index === foldAfter ? -1 : undefined}
					>
						{card}
					</li>
				))}
			</ul>
			{shown < cards.length && (
				<Button
					ref={showAllRef}
					variant="outline"
					size="sm"
					className="self-start"
					onClick={() => setShowsAll(true)}
				>
					Show {countOf(cards.length - shown, "more card", "more cards")}
					<ChevronDownIcon data-icon="inline-end" aria-hidden />
				</Button>
			)}
		</div>
	);
}
