import { expect, screen } from "storybook/test";
import preview from "#.storybook/preview";

import { FeedbackCardsInfo } from "./FeedbackCardsInfo";

const meta = preview.meta({ component: FeedbackCardsInfo });

export const Explanation = meta.story({
	globals: { viewport: { value: "mobile" } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "About feedback cards" }));
		const explanation = await screen.findByRole("dialog", { name: "About feedback cards" });
		await expect(explanation).toHaveTextContent(
			"the same problem in at least two pieces of your work",
		);
		await expect(explanation).toHaveTextContent("several pieces of work in a row");
		await expect(explanation).toHaveTextContent("stays on that work");
		await expect(explanation).toHaveTextContent("Group colors");
	},
});
