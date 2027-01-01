import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";

import { callJournal } from "./review-call-fixtures";
import { CALLS_DESCRIPTION, ReviewCalls } from "./ReviewCalls";

const meta = preview.meta({
	component: ReviewCalls,
	parameters: { layout: "padded" },
	decorators: [withStandardPage],
	tags: ["autodocs"],
	args: { state: { status: "ready", journal: callJournal("review-42") } },
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(await canvas.findByText(CALLS_DESCRIPTION)).toBeVisible();
		await expect(canvas.getByRole("list", { name: "Review calls" })).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading", { name: "Review calls" })).not.toBeInTheDocument();
	},
});

export const Empty = meta.story({
	args: { state: { status: "ready", journal: callJournal("review-42", []) } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading", { name: "Review calls" })).not.toBeInTheDocument();
	},
});

export const ErrorState = meta.story({
	name: "Error",
	args: {
		state: { status: "error", error: { status: 500 }, onRetry: fn(), pending: false },
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("We could not load the review calls")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		if (args.state.status === "error") {
			await expect(args.state.onRetry).toHaveBeenCalledOnce();
		}
	},
});

export const Hidden = meta.story({
	args: {
		state: {
			status: "ready",
			journal: { ...callJournal("review-42", []), contentState: "HIDDEN" },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The calls of this review are hidden.")).toBeVisible();
	},
});

export const Expired = meta.story({
	args: {
		state: {
			status: "ready",
			journal: { ...callJournal("review-42", []), contentState: "UNAVAILABLE" },
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("The evidence for these calls is no longer available."),
		).toBeVisible();
	},
});
