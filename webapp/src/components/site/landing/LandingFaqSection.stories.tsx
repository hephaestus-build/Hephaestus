import preview from "#.storybook/preview";
import { LandingFaqSection } from "./LandingFaqSection";

const meta = preview.meta({
	component: LandingFaqSection,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
});

export const Default = meta.story();
