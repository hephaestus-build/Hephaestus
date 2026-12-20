import preview from "#.storybook/preview";

import { AboutCallToActionSection } from "./AboutCallToActionSection";

const meta = preview.meta({
	component: AboutCallToActionSection,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
});

export const Default = meta.story();
