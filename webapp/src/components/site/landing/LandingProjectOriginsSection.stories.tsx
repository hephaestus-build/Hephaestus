import preview from "#.storybook/preview";
import { LandingProjectOriginsSection } from "./LandingProjectOriginsSection";

const meta = preview.meta({
	component: LandingProjectOriginsSection,
	parameters: { layout: "fullscreen" },
	tags: ["autodocs"],
});

export const Default = meta.story();

export const Mobile = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
});
