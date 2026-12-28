import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import type { WorkspaceNotice } from "@/api/types.gen";
import { withStandardPage } from "@/stories/decorators";
import { hoursBefore, minutesBefore } from "@/stories/story-clock";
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
	args: { workspaceSlug: "ase", state: { status: "ready", notices: [] } },
});

export const Empty = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No connection notices yet.")).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Connection notices" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
});

export const Open = meta.story({
	args: {
		state: {
			status: "ready",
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
		state: {
			status: "ready",
			notices: [
				{
					tool: "GITLAB",
					cause: "WEBHOOK_UNAVAILABLE",
					action: "GRANT_WEBHOOK_ACCESS",
					openedAt: hoursBefore(1),
				},
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: "Hephaestus could not confirm a webhook in GitLab" }),
		).toHaveAttribute("href", "/w/ase/integrations/gitlab");
	},
});

export const Closed = meta.story({
	args: { state: { status: "ready", notices: [{ ...suspension, closedAt: minutesBefore(5) }] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Connection notices" })).toBeVisible();
		await expect(canvas.getByText("The app is suspended in GitHub")).toBeVisible();
		await expect(canvas.getByText(/Opened/u)).toHaveTextContent("Opened about 3 hours ago");
		await expect(canvas.getByText(/Closed/u)).toHaveTextContent("Closed 5 minutes ago");
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});

const retry = fn();

export const FailedLoad = meta.story({
	args: { state: { status: "error", error: new Error("Offline"), pending: false, onRetry: retry } },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("heading", { name: "Connection notices" })).toBeVisible();
		await expect(canvas.getByText("We could not load connection notices")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry (connection notices)" }));
		await expect(retry).toHaveBeenCalledOnce();
	},
});
