import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";

import { reviewSteps } from "./review-step-fixtures";
import { ReviewSteps, STEPS_DESCRIPTION } from "./ReviewSteps";

const meta = preview.meta({
	component: ReviewSteps,
	parameters: { layout: "padded" },
	decorators: [withStandardPage],
	tags: ["autodocs"],
	args: { state: { status: "ready", steps: reviewSteps } },
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText(STEPS_DESCRIPTION)).toBeVisible();
		await expect(canvas.getByRole("list", { name: "Steps" })).toBeVisible();
	},
});

/** The section waits, because most reviews store no steps. */
export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading", { name: "Steps" })).not.toBeInTheDocument();
	},
});

/** A review without stored steps has no section. */
export const Empty = meta.story({
	args: { state: { status: "ready", steps: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading", { name: "Steps" })).not.toBeInTheDocument();
	},
});

export const Inspect = meta.story({
	args: { onInspect: fn() },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Inspect Reading the linked issue" }));
		await expect(args.onInspect).toHaveBeenCalledWith(reviewSteps[1]);
	},
});
export const Unavailable = meta.story({
	args: {
		state: { status: "error", error: new Error("Unavailable"), onRetry: fn(), pending: false },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load the steps")).toBeVisible();
	},
});
