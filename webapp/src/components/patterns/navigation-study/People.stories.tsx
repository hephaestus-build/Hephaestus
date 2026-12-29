import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Navigation } from "@/stories/navigation/Navigation";

const meta = preview.meta({
	component: Navigation,
	parameters: {
		layout: "fullscreen",
		docs: { story: { inline: false, height: "900px" } },
		chromatic: { viewports: [390, 1440] },
	},
});

/** Main has a directory and provider icons. PR #8257 adds person pages. The two source trees and their combined access view are proposed. Provider UI will supply the final source links. */
export const Atlas = meta.story({
	args: { start: "People" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "People", level: 1 })).toBeVisible();
	},
});
