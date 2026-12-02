import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { AskHephaestusDisclosure } from "./AskHephaestusDisclosure";
import { WORKSPACE_NAME } from "./fixtures";

/**
 * The line under every Ask Hephaestus conversation: an AI system answers, the workspace that uses
 * it is named, and it can be wrong. It is real text, not an icon or a badge.
 */
const meta = preview.meta({
	component: AskHephaestusDisclosure,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: { workspace: { name: WORKSPACE_NAME } },
});

/** It names the workspace that uses Hephaestus. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				`Hephaestus is an AI system that the ${WORKSPACE_NAME} workspace uses. Its answers can be wrong, so check anything important before you rely on it.`,
			),
		).toBeVisible();
	},
});

/** While the workspace's name is not read yet, it still names the workspace. */
export const WorkspaceNameLoading = meta.story({
	args: { workspace: {} },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(/^Hephaestus is an AI system that this workspace uses\./u),
		).toBeVisible();
	},
});

/** The person's own place belongs to no workspace, so the line names none. */
export const OwnPlace = meta.story({
	args: { workspace: undefined },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"Hephaestus is an AI system. Its answers can be wrong, so check anything important before you rely on it.",
			),
		).toBeVisible();
	},
});
