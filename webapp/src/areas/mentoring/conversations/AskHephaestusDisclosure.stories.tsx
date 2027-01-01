import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { AskHephaestusDisclosure } from "./AskHephaestusDisclosure";
import { WORKSPACE_NAME } from "./fixtures";

/**
 * The line under every Ask Hephaestus conversation: an AI system answers, this workspace uses it,
 * and it can be wrong. It also says who can read the conversation. It is real text, not an icon or
 * a badge.
 */
const meta = preview.meta({
	component: AskHephaestusDisclosure,
	parameters: { layout: "centered" },
	args: { workspaceName: WORKSPACE_NAME },
});

/** It names the workspace that uses Hephaestus. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				`Hephaestus is an AI system that the ${WORKSPACE_NAME} workspace uses. Its answers can be wrong, so check anything important before you rely on it.`,
			),
		).toBeVisible();
		await expect(canvas.getByText(/^Only you can open this conversation/u)).toBeVisible();
		await expect(canvas.getByRole("link", { name: /Who can see what/u })).toHaveAttribute(
			"href",
			expect.stringContaining("user/privacy#who-can-see-what"),
		);
	},
});

/** While the workspace's name is not read yet, it still names the workspace. */
export const WorkspaceNameLoading = meta.story({
	args: { workspaceName: undefined },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(/^Hephaestus is an AI system that this workspace uses\./u),
		).toBeVisible();
	},
});
