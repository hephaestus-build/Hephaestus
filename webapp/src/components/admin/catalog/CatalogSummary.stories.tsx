import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoOverflowingElement } from "@/stories/reflow";

import { CatalogSummary } from "./CatalogSummary";

const meta = preview.meta({
	component: CatalogSummary,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		onReviewChanges: fn(),
		counts: { reviewRules: 0, wording: 0, groupAppearance: 0, removedDefaults: 0 },
	},
});

export const NothingToReview = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: "Review changes" })).toBeNull();
		await expect(canvas.queryByText(/Hephaestus change/u)).toBeNull();
	},
});

export const UpdatesWaiting = meta.story({
	args: { counts: { reviewRules: 2, wording: 5, groupAppearance: 1, removedDefaults: 0 } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("2 updates would change review rules")).toBeVisible();
		await expect(canvas.getByText("5 updates would change wording or guidance")).toBeVisible();
		await expect(canvas.getByText("1 update would change group appearance")).toBeVisible();
		await expect(canvas.getByText("8 Hephaestus changes need review")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Review changes" })).toBeVisible();
	},
});

export const RemovedDefault = meta.story({
	args: { counts: { reviewRules: 0, wording: 0, groupAppearance: 0, removedDefaults: 1 } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("1 Hephaestus change needs review")).toBeVisible();
		await expect(canvas.getByText("1 entry is no longer in Hephaestus defaults")).toBeVisible();
	},
});

export const ReviewingChanges = meta.story({
	args: { ...UpdatesWaiting.input.args, reviewing: true },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: "Review changes" })).not.toBeInTheDocument();
	},
});

export const NarrowViewport = meta.story({
	args: UpdatesWaiting.input.args,
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvasElement }) => {
		await expectNoOverflowingElement(canvasElement);
	},
});
