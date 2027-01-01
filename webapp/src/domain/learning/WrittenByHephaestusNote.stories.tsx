import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { WRITTEN_BY_HEPHAESTUS, WrittenByHephaestusNote } from "./WrittenByHephaestusNote";

const meta = preview.meta({
	component: WrittenByHephaestusNote,
	parameters: { layout: "centered" },
});

/** Real words that a screen reader reads, not an icon. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText(WRITTEN_BY_HEPHAESTUS)).toBeVisible();
	},
});
