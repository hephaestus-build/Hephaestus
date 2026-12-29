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

/** Main has web controls. PR #8256 explores personal support on the web. These native tabs and the workspace drawer are a proposed sketch. The native apps have no such screens yet. */
export const Tabs = meta.story({
	args: { start: "Mentoring", native: true, reader: "member", workspaces: "several" },
	globals: { viewport: { value: "phone390" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Mentoring", level: 1 })).toBeVisible();
	},
});
