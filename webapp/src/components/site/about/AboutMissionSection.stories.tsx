import preview from "#.storybook/preview";

import { AboutMissionSection } from "./AboutMissionSection";

const meta = preview.meta({
	component: AboutMissionSection,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
});

export const Default = meta.story();
