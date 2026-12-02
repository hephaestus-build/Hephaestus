import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { PlainTextWithLinks } from "./PlainTextWithLinks";

const meta = preview.meta({
	component: PlainTextWithLinks,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		text: "Talk to the student counselling service: https://example.org/help.\nOr call 0800 123 456.",
	},
});

/** The address becomes a link without the full stop after it, and the line break stays. */
export const WithLink = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /example\.org\/help/u })).toHaveAttribute(
			"href",
			"https://example.org/help",
		);
		await expect(canvas.getByText(/Or call 0800 123 456\./u)).toBeVisible();
	},
});

/** Markup is text: nothing in it is rendered, and only web addresses link. */
export const MarkupStaysText = meta.story({
	args: { text: "<b>Help</b> at javascript:alert(1) or [here](https://example.org)" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/<b>Help<\/b>/u)).toBeVisible();
		await expect(canvas.getAllByRole("link")).toHaveLength(1);
	},
});

export const Dark = meta.story({
	globals: { theme: "dark" },
});
