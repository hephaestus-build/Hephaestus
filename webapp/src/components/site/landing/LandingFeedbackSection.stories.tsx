import preview from "#.storybook/preview";

import { LandingFeedbackSection } from "./LandingFeedbackSection";

const meta = preview.meta({
	component: LandingFeedbackSection,
	tags: ["autodocs"],
});

export const Default = meta.story();
