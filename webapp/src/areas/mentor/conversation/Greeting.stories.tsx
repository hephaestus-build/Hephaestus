import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { Greeting } from "./Greeting";

/**
 * The welcome of a conversation that has not started. Its example questions are about the
 * workspace's practices, so each one works before any review of the developer's work.
 */
const meta = preview.meta({
	component: Greeting,
	parameters: { layout: "centered" },
	args: { onAsk: fn() },
});

/** Selecting an example hands its words to the composer; it sends nothing. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const examples = canvas.getByRole("list", { name: "Example questions" });
		await expect(examples).toBeVisible();
		await userEvent.click(
			canvas.getByRole("button", { name: "Which practices apply in this workspace?" }),
		);
		await expect(args.onAsk).toHaveBeenLastCalledWith("Which practices apply in this workspace?");
	},
});

export const AskFromTheGuide = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const question = "What example does the practice guide give?";
		await userEvent.click(canvas.getByRole("button", { name: question }));
		await expect(args.onAsk).toHaveBeenLastCalledWith(question);
	},
});

/** Without a way to ask, the welcome offers no examples. */
export const WithoutExamples = meta.story({
	args: { onAsk: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("list", { name: "Example questions" })).toBeNull();
	},
});
