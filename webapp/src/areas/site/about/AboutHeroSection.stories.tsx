import preview from "#.storybook/preview";

import { AboutHeroSection } from "./AboutHeroSection";

const meta = preview.meta({
	component: AboutHeroSection,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
});

export const Default = meta.story();
