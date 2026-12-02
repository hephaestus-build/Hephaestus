import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { WorkspaceChooser } from "~/components/report/WorkspaceChooser";

const meta = preview.meta({
	component: WorkspaceChooser,
	tags: ["autodocs"],
	args: {
		choices: [
			{ slug: "team", displayName: "Team" },
			{ slug: "course", displayName: "Course" },
		],
		value: "team",
		onChange: fn(),
	},
});

export const Default = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByRole("radio", { name: "Team" })).toBeChecked();
		// Arrow keys move within the group, as for any native radio group.
		canvas.getByRole("radio", { name: "Team" }).focus();
		await userEvent.keyboard("{ArrowDown}");
		await expect(canvas.getByRole("radio", { name: "Course" })).toHaveFocus();
		await expect(args.onChange).toHaveBeenCalledWith("course");
	},
});
