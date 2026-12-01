import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { WRITTEN_BY_HEPHAESTUS, WrittenByHephaestusNote } from "./WrittenByHephaestusNote";

/**
 * The AI label under text that Hephaestus wrote: observations, problems and feedback, on the
 * developer's pages and in practice reviews in workspace administration. It has no data, so it has no
 * loading or error state.
 */
const meta = preview.meta({
	component: WrittenByHephaestusNote,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
});

/** Real words that a screen reader reads, not an icon. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText(WRITTEN_BY_HEPHAESTUS)).toBeVisible();
	},
});
