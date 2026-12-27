import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { ProductFeedbackButton } from "./ProductFeedbackButton";

const meta = preview.meta({
	component: ProductFeedbackButton,
	args: { onSendFeedback: fn(), onPrepare: fn() },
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
	play: async ({ args, canvas, userEvent }) => {
		const button = canvas.getByRole("button", { name: "Send feedback about Hephaestus" });
		await expect(canvas.getByText("Send feedback")).toBeVisible();
		await expect(button.getAttribute("aria-keyshortcuts")).toMatch(/(?:Control|Meta)\+Shift\+F/u);
		await userEvent.tab();
		await expect(button).toHaveFocus();
		await expect(args.onPrepare).toHaveBeenCalled();
		await userEvent.keyboard("{Enter}");
		await expect(args.onSendFeedback).toHaveBeenCalledOnce();
	},
});

export const Compact = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ args, canvas, userEvent }) => {
		const button = canvas.getByRole("button", { name: "Send feedback about Hephaestus" });
		await expect(canvas.getByText("Send feedback")).not.toBeVisible();
		await expect(button.getBoundingClientRect().width).toBe(button.getBoundingClientRect().height);
		await userEvent.click(button);
		await expect(args.onSendFeedback).toHaveBeenCalledOnce();
	},
});
