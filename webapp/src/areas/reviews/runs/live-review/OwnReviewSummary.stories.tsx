import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { ownItemTrace } from "@/mocks/fixtures/review-items";
import { expectNoPageOverflow } from "@/stories/reflow";

import { OwnReviewSummary } from "./OwnReviewSummary";

const { review } = ownItemTrace;

const meta = preview.meta({
	component: OwnReviewSummary,
	parameters: { layout: "padded" },
	args: { state: { status: "ready", review } },
});

export const Ready = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 2, name: /#1423/u })).toBeVisible();
	},
});

/** An admin stopped the review, so it says what that means for the reader. */
export const Cancelled = meta.story({
	args: { state: { status: "ready", review: { ...review, status: "CANCELLED" } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Canceled")).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Loading review…")).toBeVisible();
	},
});

export const Failed = meta.story({
	args: {
		state: { status: "error", error: new Error("Request failed"), onRetry: fn(), pending: false },
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		if (args.state.status === "error") {
			await expect(args.state.onRetry).toHaveBeenCalledOnce();
		}
	},
});

export const NarrowScreen = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
