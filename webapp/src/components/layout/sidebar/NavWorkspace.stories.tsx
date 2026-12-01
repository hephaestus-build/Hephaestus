import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { NavWorkspace } from "./NavWorkspace";
import { withSidebarFrame } from "./sidebar-story-frame";

const meta = preview.meta({
	component: NavWorkspace,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: { workspaceSlug: "aet", practicesEnabled: true },
	decorators: [withSidebarFrame],
});
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "Workspace" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Teams" })).toHaveAttribute(
			"href",
			"/w/aet/teams",
		);
	},
});
export const PracticesOff = meta.story({
	args: { practicesEnabled: false },
	play: async ({ canvas }) => {
		await expect(
			canvas.queryByRole("link", { name: "Practices across the workspace" }),
		).not.toBeInTheDocument();
		await expect(canvas.getByRole("link", { name: "Workspace activity" })).toBeVisible();
	},
});
