import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { bundledGuidance, bundledPractice } from "@/stories/practice-guidance-story-mock-data";

import { PracticeGuidanceOnly } from "./PracticeGuidanceOnly";
import type { PracticeGuidanceState } from "./PracticeIntro";

const ready = { status: "ready", ...bundledGuidance } satisfies PracticeGuidanceState;

/**
 * A practice with no standing for the reader, as its level shows it: from its words and guidance
 * alone, while they load, or why they cannot be shown.
 */
const meta = preview.meta({
	component: PracticeGuidanceOnly,
	parameters: { layout: "padded" },
	args: { words: bundledPractice, guidance: ready },
	argTypes: {
		// A discriminated union renders as a free-text box, which cannot produce a valid value.
		guidance: { control: false },
	},
	tags: ["autodocs"],
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("This practice offers guidance without automated review."),
		).toBeVisible();
		await expect(canvas.getByText(bundledPractice.whyItMatters)).toBeVisible();
		await expect(
			canvas.getByRole("heading", { level: 3, name: /^Practice guide · \d+ min read$/u }),
		).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { guidance: { status: "loading" } },
	play: async ({ canvas }) => {
		canvas.getByText("Loading this practice…");
		await expect(
			canvas.queryByText("This practice offers guidance without automated review."),
		).toBeNull();
	},
});

/** The server answers 404 for a practice that this workspace does not review, which offers no retry. */
export const NotFound = meta.story({
	args: { guidance: { status: "error", pending: false, error: { status: 404 }, onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/We could not find this practice\./u)).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Retry" })).toBeNull();
	},
});

/** Any other failure says nothing about whether the practice exists, so it offers the retry. */
export const LoadFailed = meta.story({
	args: {
		guidance: { status: "error", pending: false, error: new Error("Unavailable"), onRetry: fn() },
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("We could not load this practice")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		if (args.guidance.status !== "error") {
			throw new Error("Expected the guidance to have failed.");
		}
		await expect(args.guidance.onRetry).toHaveBeenCalledOnce();
	},
});

/** While the practice is read again, Retry waits and says so. */
export const RetryPending = meta.story({
	args: {
		guidance: { status: "error", pending: true, error: new Error("Unavailable"), onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retrying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** A practice with no words, picture or guide: the level says only that it is not reviewed. */
export const NothingToExplain = meta.story({
	args: {
		words: { whyItMatters: null, whatGoodLooksLike: null },
		guidance: { ...ready, visual: null, guide: null },
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("This practice offers guidance without automated review."),
		).toBeVisible();
		await expect(canvas.queryByRole("region", { name: "Introduction" })).toBeNull();
		await expect(canvas.queryByRole("heading")).toBeNull();
	},
});
