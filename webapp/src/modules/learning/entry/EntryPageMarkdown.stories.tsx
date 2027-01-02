import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { shippedPractice } from "@/stories/practice-guidance-story-mock-data";

import { EntryPageMarkdown } from "./EntryPageMarkdown";

/**
 * The page of a competency or a practice, as a member reads it. A picture is drawn where the text
 * names its file.
 */
const meta = preview.meta({
	component: EntryPageMarkdown,
	parameters: { layout: "padded" },
	args: {
		page: shippedPractice.page,
		pictures: [
			{ fileName: "split-order.svg", svg: shippedPractice.splitOrder },
			{ fileName: "visual.svg", svg: shippedPractice.visual.svg },
		],
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 4, name: "How to do it" })).toBeVisible();
		await expect(
			canvas.getByRole("img", { name: /^Three changes follow in order/u }),
		).toBeVisible();
	},
});

/** The page draws only its own pictures: a file that it does not carry, and an address elsewhere, show nothing. */
export const OnlyItsOwnPictures = meta.story({
	args: {
		page: "Before.\n\n![Not here](missing.svg)\n\n![Elsewhere](https://example.com/picture.svg)\n\nAfter.",
	},
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByText("After.")).toBeVisible();
		await expect(canvas.queryByRole("img")).toBeNull();
		await expect(canvasElement.querySelector("img")).toBeNull();
	},
});
