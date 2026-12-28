import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import type { WorkspaceNotice } from "@/api/types.gen";
import { withStandardPage } from "@/stories/decorators";
import { hoursBefore } from "@/stories/story-clock";
import { WorkspaceNotices } from "./WorkspaceNotices";

const suspension = {
	tool: "GITHUB",
	cause: "PROVIDER_SUSPENDED",
	action: "RESTORE_AT_PROVIDER",
	openedAt: hoursBefore(3),
} satisfies WorkspaceNotice;

const meta = preview.meta({
	component: WorkspaceNotices,
	decorators: [withStandardPage],
	parameters: { chromatic: { viewports: [320, 1440] } },
	args: { workspaceSlug: "ase", notices: [] },
});

export const Open = meta.story({
	args: {
		notices: [
			suspension,
			{
				tool: "SLACK",
				cause: "CREDENTIAL_REFUSED",
				action: "RECONNECT",
				openedAt: hoursBefore(4),
			},
		],
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: "The app is suspended in GitHub" }),
		).toHaveAttribute("href", "/w/ase/integrations/github");
		await expect(canvas.getByRole("link", { name: "Slack refused access" })).toHaveAttribute(
			"href",
			"/w/ase/integrations/slack",
		);
		await expect(canvas.getByText(/connect the same Slack workspace/u)).toBeVisible();
		await expect(canvas.queryByText(/disconnect Slack/iu)).toBeNull();
	},
});

export const Webhook = meta.story({
	args: {
		notices: [
			{
				tool: "GITLAB",
				cause: "WEBHOOK_UNAVAILABLE",
				action: "GRANT_WEBHOOK_ACCESS",
				openedAt: hoursBefore(1),
			},
		],
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: "Hephaestus could not confirm a webhook in GitLab" }),
		).toHaveAttribute("href", "/w/ase/integrations/gitlab");
	},
});
