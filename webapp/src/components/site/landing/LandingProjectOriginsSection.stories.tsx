import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { LandingProjectOriginsSection } from "./LandingProjectOriginsSection";

const meta = preview.meta({
	component: LandingProjectOriginsSection,
	parameters: { layout: "fullscreen" },
	tags: ["autodocs"],
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("MIT license · led by Felix T.J. Dietrich at TUM")).toBeVisible();
	},
});

export const Mobile = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
});
