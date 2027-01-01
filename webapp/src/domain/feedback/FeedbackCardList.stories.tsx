import { expect, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";
import { precedes } from "@/test/dom";

import { useExampleCards } from "./feedback-card-examples";
import {
	ADMINS_CAN_READ_ANSWERS,
	FeedbackCardList,
	type FeedbackCardListProps,
} from "./FeedbackCardList";

function OpenCards(props: FeedbackCardListProps) {
	return <FeedbackCardList {...props} cards={useExampleCards().open} />;
}

const meta = preview.meta({
	component: FeedbackCardList,
	parameters: { layout: "padded" },
	args: { label: "Open feedback", cards: [] },
	argTypes: { cards: { control: false } },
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
