import { expect } from "storybook/test";

import preview from "#.storybook/preview";

import { NoWork } from "./NoWork";

const meta = preview.meta({ component: NoWork, args: { title: "No work in this period" } });

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No work in this period")).toBeVisible();
		await expect(canvas.queryByText(/importing/u)).toBeNull();
	},
});

export const StillImporting = meta.story({
	args: { importing: ["GitHub"] },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("GitHub is still importing, so work can be missing."),
		).toBeVisible();
	},
});
