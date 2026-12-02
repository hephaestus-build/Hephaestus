import type { Meta, StoryObj } from "@storybook/react-vite";
import { expect } from "storybook/test";

import { PlainTextWithLinks } from "./PlainTextWithLinks";

const meta = {
	component: PlainTextWithLinks,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		text: "Talk to the student counselling service: https://example.org/help.\nOr call 0800 123 456.",
	},
} satisfies Meta<typeof PlainTextWithLinks>;

export default meta;
type Story = StoryObj<typeof meta>;

/** The address becomes a link without the full stop after it, and the line break stays. */
export const WithLink: Story = {
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /example\.org\/help/u })).toHaveAttribute(
			"href",
			"https://example.org/help",
		);
		await expect(canvas.getByText(/Or call 0800 123 456\./u)).toBeVisible();
	},
};

/** Markup is text: nothing in it is rendered, and only web addresses link. */
export const MarkupStaysText: Story = {
	args: { text: "<b>Help</b> at javascript:alert(1) or [here](https://example.org)" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/<b>Help<\/b>/u)).toBeVisible();
		await expect(canvas.getAllByRole("link")).toHaveLength(1);
	},
};

export const Dark: Story = {
	globals: { theme: "dark" },
};
