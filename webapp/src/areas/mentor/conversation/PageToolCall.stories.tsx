import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { PageToolCall } from "./PageToolCall";

const meta = preview.meta({
	component: PageToolCall,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { tool: "snapshot", state: { status: "read", controls: 12 } },
});

/** Hephaestus read the page that the question carried, and says how much of it. */
export const Read = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Read this page: 12 controls")).toBeVisible();
	},
});

/** A read that also opened the page's closed tabs and sections, and found one control. */
export const ReadWithClosedSections = meta.story({
	args: { tool: "query", state: { status: "read", controls: 1 } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Read this page and its closed sections: 1 control"),
		).toBeVisible();
	},
});

/** The read runs while Hephaestus answers. */
export const Running = meta.story({
	args: { state: { status: "running" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Reading this page…")).toBeVisible();
	},
});

/** The page could not be read, so the answer is not about the page. */
export const Failed = meta.story({
	args: { state: { status: "failed" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Could not read this page")).toBeVisible();
	},
});
