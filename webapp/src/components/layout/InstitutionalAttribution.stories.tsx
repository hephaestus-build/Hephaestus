import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { InstitutionalAttribution } from "./InstitutionalAttribution";

const meta = preview.meta({
	component: InstitutionalAttribution,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: /Applied Education Technologies/u }),
		).toHaveAttribute("href", "https://aet.cit.tum.de/");
		await expect(
			canvas.getByRole("link", { name: /Technical University of Munich/u }),
		).toHaveAttribute("href", "https://www.tum.de/en/");
	},
});

export const Mobile = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
});

export const DarkMode = meta.story({
	globals: { theme: "dark" },
});
