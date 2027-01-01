import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { ReadersNoticeAlert } from "./ReadersNoticeAlert";

/** Shown above the channels while a channel can get the notice about who can read its threads. */
const meta = preview.meta({
	component: ReadersNoticeAlert,
	parameters: { layout: "padded" },
	args: { count: 3, onPost: fn() },
});

export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		canvas.getByText("3 channels need a thread access notice");
		await userEvent.click(canvas.getByRole("button", { name: "Post notice…" }));
		await expect(args.onPost).toHaveBeenCalledOnce();
	},
});

export const OneChannel = meta.story({
	args: { count: 1 },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("1 channel needs a thread access notice")).toBeVisible();
	},
});
