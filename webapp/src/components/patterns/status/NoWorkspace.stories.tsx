import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { memberships } from "@/domain/integrations/tool-navigation";

import { NoWorkspace } from "./NoWorkspace";

const meta = preview.meta({
	component: NoWorkspace,
	parameters: {
		layout: "centered",
		docs: {
			description: {
				component:
					"Empty-state screen shown when a user has no workspace membership. It offers **Create workspace** only where the creation policy lets this person create one.",
			},
		},
	},
	args: { creation: "allowed", memberships },
});

/**
 * Anyone may create a workspace here, or the reader is an instance admin.
 */
export const Default = meta.story({
	play: async ({ canvas }) => {
		// The page this fills has nothing else to name it, so its title is the page's heading.
		await expect(canvas.getByRole("heading", { level: 1, name: "No workspace" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Create workspace" })).toHaveAttribute(
			"href",
			"/workspaces/new",
		);
	},
});

/**
 * Only an instance admin may create a workspace, and the reader is not one: the page names who can help.
 */
export const InstanceAdminOnly = meta.story({
	args: { creation: "instance-admin-only" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				/Ask the person who manages your GitHub organization or GitLab group to add you/u,
			),
		).toBeVisible();
		await expect(canvas.queryByRole("link", { name: "Create workspace" })).toBeNull();
	},
});

/**
 * The creation policy is still loading: neither step is offered yet.
 */
export const PolicyLoading = meta.story({
	args: { creation: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("You are not a member of any workspace yet.")).toBeVisible();
		await expect(canvas.queryByRole("link", { name: "Create workspace" })).toBeNull();
	},
});
