import { ChevronDownIcon, EyeIcon } from "lucide-react";
import { type ReactNode, type RefObject, useId, useState } from "react";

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
	/**
	 * The heading above the list. It takes focus when the card with focus leaves the list, such as a
	 * card that closes after the reader's answer. Give it `tabIndex={-1}`.
	 */
	heading: RefObject<HTMLElement | null>;
}

/** One card. When it leaves while it holds focus, the heading of the list takes the focus. */
function CardItem({
	id,
	heading,
	children,
}: Pick<FeedbackCardListProps, "heading"> & { id?: string; children: ReactNode }) {
	const ref = useFocusOnLeave(heading);
	return (
		// With an id, it is the place for focus when the button that showed the rest has gone.
		<li ref={ref} id={id} tabIndex={id === undefined ? undefined : -1}>
			{children}
		</li>
	);
}

/**
 * Feedback cards under the sentence that says who reads an answer. "Helpful" and "Addressed" save
 * with one press and without a form. Thus the sentence stands above the first card, in view before
 * that press, and not in a tooltip. It is part of the list, so a page that shows cards through this
 * list cannot leave it out. Without a card there is no answer to give, and the list shows nothing.
 */
export function FeedbackCardList({ label, cards, foldAfter, heading }: FeedbackCardListProps) {
	const [seen, setSeen] = useState<ReadonlySet<string>>(new Set());
	// The first card that the button showed. It takes the focus when the button has gone.
	const [restFrom, setRestFrom] = useState<string>();
	const firstOfTheRest = useId();
	const showAllRef = useFocusOnLeave(firstOfTheRest);
	if (cards.length === 0) {
		return null;
	}
	const folds = foldAfter !== undefined && restFrom === undefined;
	// A card that the reader has seen stays when a newer card moves it past the fold: it can hold
	// an answer in writing.
	const shown = folds ? cards.filter(({ id }, index) => index < foldAfter || seen.has(id)) : cards;
	if (shown.some(({ id }) => !seen.has(id))) {
		setSeen(new Set([...seen, ...shown.map(({ id }) => id)]));
	}
	const rest = cards.filter(({ id }) => !shown.some((card) => card.id === id));
	return (
		<div className="flex flex-col gap-4">
			<p className="flex items-start gap-1.5 text-sm text-muted-foreground">
				<EyeIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
				{ADMINS_CAN_READ_ANSWERS}
			</p>
			{/* Room between the cards, so that the edge of each card parts it from the next. */}
			<ul aria-label={label} className="flex flex-col gap-6">
				{shown.map(({ id, card }) => (
					<CardItem key={id} id={id === restFrom ? firstOfTheRest : undefined} heading={heading}>
						{card}
					</CardItem>
				))}
			</ul>
			{rest[0] !== undefined && (
				<Button
					ref={showAllRef}
					variant="outline"
					size="sm"
					className="self-start"
					onClick={() => setRestFrom(rest[0]?.id)}
				>
					Show {countOf(rest.length, "more card", "more cards")}
					<ChevronDownIcon data-icon="inline-end" aria-hidden />
				</Button>
			)}
		</div>
	);
}
