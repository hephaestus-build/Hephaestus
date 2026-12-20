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
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: "Comments on your work" })).toBeChecked();
		await expect(canvas.getByText(/This choice applies in every workspace\./u)).toBeVisible();
		await expect(
			canvas.getByText(/Practice profile and your conversation with Hephaestus still get/u),
		).toBeVisible();
	},
});

export const Disabled = meta.story({
	args: {
		practiceFeedbackDeliveryEnabled: false,
	},
});

export const Loading = meta.story({
	args: {
		practiceFeedbackDeliveryEnabled: true,
		loading: true,
	},
	play: async ({ canvas }) => {
		const toggle = canvas.getByRole("switch", { name: "Comments on your work" });
		await expect(toggle).toHaveAttribute("aria-disabled", "true");
		await expect(toggle).toHaveAttribute("aria-busy", "true");
	},
});

export const Pending = meta.story({
	args: {
		practiceFeedbackDeliveryEnabled: true,
		onTogglePracticeFeedback: fn(),
		pending: true,
	},
	play: async ({ args, canvas, userEvent }) => {
		const toggle = canvas.getByRole("switch", { name: "Comments on your work" });
		await expect(toggle).toHaveAttribute("aria-busy", "true");
		await expect(toggle).not.toHaveAttribute("aria-disabled", "true");
		toggle.focus();
		await expect(toggle).toHaveFocus();
		await userEvent.keyboard(" ");
		await userEvent.click(toggle);
		await expect(toggle).toBeChecked();
		await expect(toggle).toHaveFocus();
		await expect(args.onTogglePracticeFeedback).not.toHaveBeenCalled();
	},
});
