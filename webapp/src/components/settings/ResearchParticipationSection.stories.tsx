import { expect, fn, userEvent } from "storybook/test";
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
		isLoading: {
			control: "boolean",
			description: "Whether the component is in loading state",
		},
	},
	args: { pending: false, organization: "AET", onToggleResearch: fn(), isLoading: false },
});

export const Enabled = meta.story({
	args: {
		participateInResearch: true,
	},
	play: async ({ args, canvas }) => {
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
		isLoading: true,
	},
});

export const LoadFailure = meta.story({
	args: {
		participateInResearch: false,
		isError: true,
		error: new globalThis.Error("Connection unavailable"),
		onRetry: fn(),
	},
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(args.onRetry).toHaveBeenCalledOnce();
	},
});
