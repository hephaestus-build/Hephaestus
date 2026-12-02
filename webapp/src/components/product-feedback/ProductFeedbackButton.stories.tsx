import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { ProductFeedbackButton } from "./ProductFeedbackButton";

const meta = preview.meta({
	component: ProductFeedbackButton,
	args: { onSendFeedback: fn() },
	tags: ["autodocs"],
	// The button lives in the header and shows its words by the header's width, not the window's.
	decorators: [
		(Story) => (
			<div className="@container/header">
				<Story />
			</div>
		),
	],
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", { name: "Send feedback about Hephaestus" }),
		).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Feedback options" })).toBeNull();
	},
});

export const Compact = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", { name: "Send feedback about Hephaestus" }),
		).toBeVisible();
	},
});
