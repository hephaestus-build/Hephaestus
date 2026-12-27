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
		await expect(canvas.queryByText("No connection notices yet.")).toBeNull();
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
		).toHaveAttribute("href", "/w/ase/admin/integrations");
		await expect(canvas.getByText("Slack did not confirm this token")).toBeVisible();
	},
});

export const Closed = meta.story({
	args: { state: { status: "ready", notices: [{ ...suspension, closedAt: minutesBefore(5) }] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Resolved “The app is suspended in GitHub”/u)).toBeVisible();
		await expect(canvas.queryByText("Unsuspend the app in GitHub.")).toBeNull();
	},
});

const retry = fn();

export const FailedLoad = meta.story({
	args: { state: { status: "error", error: new Error("Offline"), pending: false, onRetry: retry } },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("We could not load connection notices")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry (connection notices)" }));
		await expect(retry).toHaveBeenCalledOnce();
	},
});
