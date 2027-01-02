import preview from "#.storybook/preview";

import { getGroupVisual } from "@/domain/learning/group-visuals";

import { GroupName } from "./GroupName";

const packaging = getGroupVisual("Package", "sky");

const meta = preview.meta({
	component: GroupName,
	parameters: { layout: "centered" },
	args: {
		name: "Packaging work for review",
		icon: packaging.Icon,
		pill: packaging.pill,
	},
	argTypes: {
		// A component, not a value a control can set.
		icon: { control: false },
	},
});

/** The name in the color of the group, on the ground of the page. */
export const Default = meta.story();

/** A group without a color: the name is muted. */
export const NoColour = meta.story({ args: { pill: undefined } });
