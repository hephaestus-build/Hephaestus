import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { FeedbackTrustNote } from "./FeedbackTrustNote";

const meta = preview.meta({
	component: FeedbackTrustNote,
	parameters: { layout: "padded" },
	args: { className: "max-w-2xl text-muted-foreground" },
	tags: ["autodocs"],
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/can make mistakes/u)).toBeVisible();
		await expect(canvas.getByRole("link", { name: /Who can see what/u })).toHaveAttribute(
			"href",
			expect.stringMatching(/\/user\/privacy#who-can-see-what$/u),
		);
	},
});

export const Mobile = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
});

export const DarkMode = meta.story({
	globals: { theme: "dark" },
});
