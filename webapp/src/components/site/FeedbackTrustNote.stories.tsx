import type { Meta, StoryObj } from "@storybook/react";
import { expect } from "storybook/test";

import { FeedbackTrustNote } from "./FeedbackTrustNote";

const meta = {
	component: FeedbackTrustNote,
	parameters: { layout: "padded" },
	args: { className: "max-w-2xl text-muted-foreground" },
	tags: ["autodocs"],
} satisfies Meta<typeof FeedbackTrustNote>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Default: Story = {
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/can make mistakes/u)).toBeVisible();
		await expect(canvas.getByRole("link", { name: /Who can see what/u })).toHaveAttribute(
			"href",
			expect.stringMatching(/\/user\/privacy#who-can-see-what$/u),
		);
	},
};

export const Mobile: Story = {
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
};

export const DarkMode: Story = {
	globals: { theme: "dark" },
};
