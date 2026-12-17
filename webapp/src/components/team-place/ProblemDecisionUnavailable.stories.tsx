import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { ProblemDecisionUnavailable } from "./ProblemDecisionUnavailable";

const meta = preview.meta({
	component: ProblemDecisionUnavailable,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
});

/** A line in place of the action: no button opens a form on this problem. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Hephaestus cannot show decisions for this problem."),
		).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});
