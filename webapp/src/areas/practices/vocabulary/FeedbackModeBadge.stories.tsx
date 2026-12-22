import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { FeedbackModeBadge } from "./FeedbackModeBadge";

const meta = preview.meta({
	component: FeedbackModeBadge,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
});

export const EveryFeedbackMode = meta.story({
	args: { feedbackMode: "AUTOMATIC" },
	render: () => (
		<div className="flex flex-wrap gap-2">
			<FeedbackModeBadge feedbackMode="OFF" />
			<FeedbackModeBadge feedbackMode="ON_REQUEST" />
			<FeedbackModeBadge feedbackMode="AUTOMATIC" />
		</div>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Off")).toBeVisible();
		await expect(canvas.getByText("On request")).toBeVisible();
		await expect(canvas.getByText("Automatic")).toBeVisible();
	},
});
