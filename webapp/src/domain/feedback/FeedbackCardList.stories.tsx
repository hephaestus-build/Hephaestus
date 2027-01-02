import { useRef, useState } from "react";
import { expect, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { useFeedbackRatings } from "@/app/feedback-ratings-example";
import { Button } from "@/components/ui/button";
import { Field, FieldLabel } from "@/components/ui/field";
import { Textarea } from "@/components/ui/textarea";
import { expectNoPageOverflow } from "@/stories/reflow";
import { precedes } from "@/test/dom";

import { exampleCards } from "./feedback-card-examples";
import {
	ADMINS_CAN_READ_ANSWERS,
	FeedbackCardList,
	type FeedbackCardListProps,
} from "./FeedbackCardList";

function OpenCards(props: FeedbackCardListProps) {
	return <FeedbackCardList {...props} cards={exampleCards(useFeedbackRatings()).open} />;
}

/** Two cards under a heading. The button of a card takes the card out of the list. */
function CardsThatLeave(props: FeedbackCardListProps) {
	const heading = useRef<HTMLHeadingElement>(null);
	const [ids, setIds] = useState(["First card", "Second card"]);
	return (
		<>
			<h2 ref={heading} tabIndex={-1}>
				From Hephaestus
			</h2>
			<FeedbackCardList
				{...props}
				heading={heading}
				cards={ids.map((id) => ({
					id,
					card: (
						<article aria-label={id}>
							<Button
								variant="outline"
								size="sm"
								onClick={() => setIds(ids.filter((other) => other !== id))}
							>
								I fixed this
							</Button>
						</article>
					),
				}))}
			/>
		</>
	);
}

/** Cards with a field each, newest first. The button adds a newer card above them. */
function CardsWithANewerOne(props: FeedbackCardListProps) {
	const [ids, setIds] = useState(["Second card", "Third card", "Fourth card"]);
	return (
		<>
			<Button variant="outline" size="sm" onClick={() => setIds(["First card", ...ids])}>
				Add a newer card
			</Button>
			<FeedbackCardList
				{...props}
				cards={ids.map((id) => ({
					id,
					card: (
						<article aria-label={id}>
							<Field>
								<FieldLabel>Why {id} does not apply</FieldLabel>
								<Textarea />
							</Field>
						</article>
					),
				}))}
			/>
		</>
	);
}

const meta = preview.meta({
	component: FeedbackCardList,
	parameters: { layout: "padded" },
	args: { label: "Open feedback", cards: [], heading: { current: null } },
	argTypes: { cards: { control: false }, heading: { control: false } },
	render: (args) => <OpenCards {...args} />,
});

/**
 * "Helpful" saves with one press, and workspace admins can read that answer. So the sentence that
 * says it stands above the first card and is in view before the first button.
 */
export const TheSentenceStandsAboveTheButtons = meta.story({
	play: async ({ canvas }) => {
		const sentence = canvas.getByText(ADMINS_CAN_READ_ANSWERS);
		await expect(sentence).toBeVisible();
		const [firstCard] = within(canvas.getByRole("list", { name: "Open feedback" })).getAllByRole(
			"article",
		);
		const [firstAnswer] = canvas.getAllByRole("button", { name: "Helpful" });
		await expect(firstCard && precedes(sentence, firstCard)).toBe(true);
		await expect(sentence.getBoundingClientRect().bottom).toBeLessThanOrEqual(
			firstAnswer?.getBoundingClientRect().top ?? 0,
		);
	},
});

/**
 * On a page with more sections below, the newest cards show first. The button says how many more
 * there are. After it shows them, focus goes to the first of them.
 */
export const TheNewestCardsFirst = meta.story({
	args: { foldAfter: 2 },
	play: async ({ canvas, userEvent }) => {
		const list = canvas.getByRole("list", { name: "Open feedback" });
		await expect(within(list).getAllByRole("article")).toHaveLength(2);
		await userEvent.click(canvas.getByRole("button", { name: "Show 4 more cards" }));
		await expect(within(list).getAllByRole("article")).toHaveLength(6);
		await expect(canvas.queryByRole("button", { name: /^Show/u })).toBeNull();
		await waitFor(async () => expect(list.children[2]).toHaveFocus());
	},
});

/**
 * A newer card arrives while the reader writes on the second card. The second card stays in the
 * list with its text, although it is now the third. Only a card that the reader has not seen waits
 * behind the button.
 */
export const ANewerCardKeepsACardThatWasInView = meta.story({
	args: { foldAfter: 2 },
	render: (args) => <CardsWithANewerOne {...args} />,
	play: async ({ canvas, userEvent }) => {
		const list = canvas.getByRole("list", { name: "Open feedback" });
		const field = canvas.getByRole("textbox", { name: "Why Third card does not apply" });
		await userEvent.type(field, "The refactor was agreed.");
		await expect(canvas.getByRole("button", { name: "Show 1 more card" })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Add a newer card" }));
		await expect(
			within(list)
				.getAllByRole("article")
				.map((card) => card.getAttribute("aria-label")),
		).toStrictEqual(["First card", "Second card", "Third card"]);
		await expect(field).toHaveValue("The refactor was agreed.");
		await userEvent.click(canvas.getByRole("button", { name: "Show 1 more card" }));
		await waitFor(async () => expect(list.children[3]).toHaveFocus());
	},
});

/**
 * An answer can close a card, and the card then leaves the list with the button that had focus.
 * The heading above the list takes the focus, also when the last card leaves.
 */
export const ACardThatLeavesGivesFocusToTheHeading = meta.story({
	render: (args) => <CardsThatLeave {...args} />,
	play: async ({ canvas, userEvent }) => {
		const heading = canvas.getByRole("heading", { name: "From Hephaestus" });
		await userEvent.click(
			within(canvas.getByRole("article", { name: "First card" })).getByRole("button"),
		);
		await waitFor(async () => expect(heading).toHaveFocus());
		const last = within(canvas.getByRole("article", { name: "Second card" })).getByRole("button");
		await userEvent.click(last);
		await expect(canvas.queryByRole("list")).toBeNull();
		await waitFor(async () => expect(heading).toHaveFocus());
	},
});

/** Without a card there is no answer to give, so the list and its sentence do not show. */
export const NoCards = meta.story({
	render: (args) => <FeedbackCardList {...args} />,
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(ADMINS_CAN_READ_ANSWERS)).toBeNull();
		await expect(canvas.queryByRole("list")).toBeNull();
	},
});

export const OnAPhone = meta.story({
	globals: { viewport: { value: "phone390" } },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		await expect(canvas.getByText(ADMINS_CAN_READ_ANSWERS)).toBeVisible();
	},
});
