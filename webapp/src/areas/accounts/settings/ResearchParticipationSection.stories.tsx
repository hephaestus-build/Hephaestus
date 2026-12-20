import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { ResearchParticipationSection } from "./ResearchParticipationSection";

const meta = preview.meta({
	component: ResearchParticipationSection,
	parameters: {
		layout: "centered",
	},
	tags: ["autodocs"],
	argTypes: {
		participateInResearch: {
			control: "boolean",
			description: "Whether the user participates in research",
		},
		onToggleResearch: {
			description: "Callback when the research participation setting changes",
		},
	},
	args: {
		organization: "AET",
		onToggleResearch: fn(),
		retryPending: false,
	},
});

export const Enabled = meta.story({
	args: {
		participateInResearch: true,
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText(/AET, may use your data for research/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("switch", { name: "Allow research use of my data" }));
		await expect(args.onToggleResearch).toHaveBeenCalledWith(false);
	},
});

export const NotParticipating = meta.story({
	args: {
		participateInResearch: false,
	},
});

export const Loading = meta.story({
	args: {
		participateInResearch: true,
		loading: true,
	},
	play: async ({ canvas }) => {
		const toggle = canvas.getByRole("switch", { name: "Allow research use of my data" });
		await expect(toggle).toHaveAttribute("aria-disabled", "true");
		await expect(toggle).toHaveAttribute("aria-busy", "true");
	},
});

export const Pending = meta.story({
	args: {
		participateInResearch: false,
		onToggleResearch: fn(),
		pending: true,
	},
	play: async ({ args, canvas, userEvent }) => {
		const toggle = canvas.getByRole("switch", { name: "Allow research use of my data" });
		await expect(toggle).toHaveAttribute("aria-busy", "true");
		await expect(toggle).not.toHaveAttribute("aria-disabled", "true");
		toggle.focus();
		await expect(toggle).toHaveFocus();
		await userEvent.keyboard(" ");
		await userEvent.click(toggle);
		await expect(toggle).not.toBeChecked();
		await expect(toggle).toHaveFocus();
		await expect(args.onToggleResearch).not.toHaveBeenCalled();
	},
});

export const LoadFailure = meta.story({
	args: {
		participateInResearch: false,
		isError: true,
		error: new globalThis.Error("Connection unavailable"),
		onRetry: fn(),
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(args.onRetry).toHaveBeenCalledOnce();
	},
});
