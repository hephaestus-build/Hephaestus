import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { getGroupVisual } from "@/components/practice-vocabulary/group-visuals";

import { GroupName } from "./GroupName";

const packaging = getGroupVisual("Package", "sky");

const meta = preview.meta({
	component: GroupName,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: {
		name: "Packaging work for review",
		icon: packaging.Icon,
		pill: packaging.pill,
		onOpen: fn(),
	},
	argTypes: {
		// A component, not a value a control can set.
		icon: { control: false },
	},
});

/** The name is a link in the group's colour, on the page's ground rather than a pill's. */
export const Default = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Packaging work for review" }));
		await expect(args.onOpen).toHaveBeenCalledOnce();
	},
});

/** Without a way to open the group, the name is a word: no button, no hover. */
export const Plain = meta.story({
	args: { onOpen: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

/** A practice in no group: the name is muted grey rather than any group's colour. */
export const NoColour = meta.story({
	args: { name: "Unassigned", pill: undefined },
});
