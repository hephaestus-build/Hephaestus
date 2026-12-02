import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { FeedbackModeSourceNote } from "./FeedbackModeSourceNote";

const meta = preview.meta({
	component: FeedbackModeSourceNote,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { source: { kind: "inherited", from: "the workspace default" } },
});

export const FromTheWorkspace = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Follows the workspace default")).toBeVisible();
	},
});

export const FromItsGroup = meta.story({
	args: { source: { kind: "inherited", from: "Review-ready work" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Follows Review-ready work")).toBeVisible();
	},
});

export const ChosenHere = meta.story({
	args: { source: { kind: "chosen" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Set for this practice")).toBeVisible();
	},
});
