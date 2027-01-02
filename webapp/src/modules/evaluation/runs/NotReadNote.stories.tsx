import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { NotReadNote } from "./NotReadNote";

const meta = preview.meta({
	component: NotReadNote,
	parameters: { layout: "centered" },
});

export const PartLeftOut = meta.story({
	args: { notRead: "Hidden layers and images were not read." },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hidden layers and images were not read.")).toBeVisible();
	},
});
