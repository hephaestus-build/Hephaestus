import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { PracticeWorkStrip } from "./PracticeWorkStrip";

const meta = preview.meta({
	component: PracticeWorkStrip,
	parameters: { layout: "padded" },
	args: {
		openHistory: <a href="#practice-history">Work reviewed for this practice</a>,
		marks: [
			{ id: "1", label: "Oct 2 · Not met", outcome: "NOT_MET" },
			{ id: "2", label: "Oct 4 · Could not determine", outcome: "COULD_NOT_DETERMINE" },
			{ id: "3", label: "Oct 8 · Met", outcome: "MET" },
		],
	},
});

export const LatestReviews = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: /latest reviews/iu })).toBeVisible();
		await expect(canvas.getByRole("link", { name: /work reviewed/iu })).toBeVisible();
	},
});

export const Empty = meta.story({
	args: { marks: [] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("list")).not.toBeInTheDocument();
	},
});
