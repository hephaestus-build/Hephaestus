import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { LandingFaqSection } from "./LandingFaqSection";

const meta = preview.meta({
	component: LandingFaqSection,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
});

export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Where does feedback appear?" }));
		await expect(
			canvas.getByText(
				/By default, feedback on the work waits for a workspace admin’s approval and posts only while the work is open\./u,
			),
		).toBeVisible();
	},
});
