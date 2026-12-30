import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { AUTOMATION } from "@/stories/activity-story-data";
import { withStandardPage } from "@/stories/decorators";

import { ActivityAutomationList } from "./ActivityAutomationList";

const meta = preview.meta({
	parameters: { layout: "fullscreen" },
	component: ActivityAutomationList,
	decorators: [withStandardPage],
	args: { automation: AUTOMATION },
});

/** In name order, with no position, and each says why it is automation. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getAllByRole("link").map((link) => link.querySelector("bdi")?.textContent),
		).toStrictEqual(["dependabot[bot]", "Release Robot"]);
		await expect(canvas.getByText("Bot")).toBeVisible();
		await expect(canvas.getByText("Treated as automation")).toBeVisible();
	},
});

export const Empty = meta.story({
	args: { automation: [] },
	play: async ({ canvas }) => {
		await expect(canvas.queryAllByRole("link")).toHaveLength(0);
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });
