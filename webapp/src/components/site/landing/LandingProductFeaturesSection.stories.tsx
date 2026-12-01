import preview from "#.storybook/preview";

import { LandingProductFeaturesSection } from "./LandingProductFeaturesSection";

const meta = preview.meta({
	component: LandingProductFeaturesSection,
	parameters: { layout: "fullscreen" },
	tags: ["autodocs"],
});

export const Default = meta.story();

export const Mobile = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
});

export const DarkMode = meta.story({
	globals: { theme: "dark" },
});
