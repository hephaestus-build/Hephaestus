import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { LandingFaqSection } from "./LandingFaqSection";

const meta = preview.meta({
	component: LandingFaqSection,
	parameters: { layout: "fullscreen" },
	tags: ["autodocs"],
});

export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Where will I find your feedback?" }));
		await expect(
			canvas.getByText(
				/If your workspace allows it, I can also comment on your pull or merge requests\./u,
			),
		).toBeVisible();
	},
});
