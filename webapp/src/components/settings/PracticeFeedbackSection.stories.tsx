import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { PracticeFeedbackSection } from "./PracticeFeedbackSection";

const meta = preview.meta({
	component: PracticeFeedbackSection,
	parameters: {
		layout: "centered",
	},
	tags: ["autodocs"],
	args: {
		onTogglePracticeFeedback: fn(),
	},
});

export const Enabled = meta.story({
	args: {
		practiceFeedbackDeliveryEnabled: true,
		isLoading: false,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: "Comments on your work" })).toBeChecked();
		await expect(canvas.getByText(/This choice applies in every workspace\./u)).toBeVisible();
	},
});

export const Disabled = meta.story({
	args: {
		practiceFeedbackDeliveryEnabled: false,
		isLoading: false,
	},
});

export const Loading = meta.story({
	args: {
		practiceFeedbackDeliveryEnabled: true,
		isLoading: true,
	},
});
