import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { WorkspaceIntegrationNotEnabled } from "./WorkspaceIntegrationNotEnabled";

const meta = preview.meta({
	component: WorkspaceIntegrationNotEnabled,
	args: { displayName: "Outline", doc: "outlineIntegration" },
});

/** Names the integration and points at the guide an operator follows to enable it. */
export const Outline = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Outline is not enabled on this instance")).toBeVisible();
		await expect(
			canvas.getByRole("link", { name: /enables the Outline integration/u }),
		).toHaveAttribute("href", expect.stringContaining("admin/connect-outline"));
	},
});

export const Slack = meta.story({
	args: { displayName: "Slack", doc: "slackIntegration" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Slack is not enabled on this instance")).toBeVisible();
	},
});
