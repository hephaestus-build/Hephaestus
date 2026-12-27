import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { NotReadNote } from "./NotReadNote";

/**
 * The one line beside an observation that says what Hephaestus did not read. It is shown where the
 * observation is shown in full: on the developer's practice page, in practice reviews, in a practice
 * trial and on a team's review.
 */
const meta = preview.meta({
	component: NotReadNote,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
});

export const PartLeftOut = meta.story({
	args: { notRead: "Hidden layers and images were not read." },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hidden layers and images were not read.")).toBeVisible();
	},
});

/** Nothing was left out, so there is no line. */
export const NothingLeftOut = meta.story({
	args: { notRead: null },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/not read/u)).not.toBeInTheDocument();
	},
});
