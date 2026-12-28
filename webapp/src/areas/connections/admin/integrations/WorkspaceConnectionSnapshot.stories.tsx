import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";

import {
	type ConnectionSnapshot,
	WorkspaceConnectionSnapshot,
} from "./WorkspaceConnectionSnapshot";

const github: ConnectionSnapshot = {
	entry: {
		kind: "GITHUB",
		displayName: "GitHub",
		managedAtProvider: true,
		connectionId: 1,
		connectionState: "ACTIVE",
		credentialsStored: false,
		nextAction: "SYNC",
	},
	sync: {
		status: "ready",
		statusRead: {
			kind: "GITHUB",
			connectionId: 1,
			connectionState: "ACTIVE",
			health: "HEALTHY",
			freshness: "FRESH",
			lastSuccessfulSyncAt: new Date("2026-10-20T09:21:00Z"),
			resourceCounts: { total: 12, errored: 0, pending: 0, stale: 0 },
			backfillSupported: true,
		},
	},
};

const meta = preview.meta({
	component: WorkspaceConnectionSnapshot,
	decorators: [withStandardPage],
	args: { workspaceSlug: "acme", view: { status: "ready", connections: [github] } },
});

export const Synced = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Last synced/u)).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Open GitHub" })).toHaveAttribute(
			"href",
			"/w/acme/admin/integrations/scm",
		);
	},
});

export const Loading = meta.story({ args: { view: { status: "loading" } } });
export const Empty = meta.story({ args: { view: { status: "ready", connections: [] } } });
export const UncheckedSync = meta.story({
	args: {
		view: {
			status: "ready",
			connections: [
				{
					...github,
					sync: { status: "error", error: new Error("Unavailable"), pending: false, onRetry: fn() },
				},
			],
		},
	},
});
export const ReadError = meta.story({
	args: {
		view: { status: "error", error: new Error("Unavailable"), pending: false, onRetry: fn() },
	},
});

export const OneSourceFails = meta.story({
	args: {
		view: {
			status: "ready",
			connections: [
				github,
				{
					entry: {
						kind: "OUTLINE",
						displayName: "Outline",
						managedAtProvider: false,
						connectionId: 2,
						connectionState: "ACTIVE",
						credentialsStored: true,
						nextAction: "CONNECT",
						problem: { type: "CREDENTIAL_REFUSED", action: "REPLACE_TOKEN" },
					},
					sync: { status: "error", error: new Error("Unavailable"), pending: false, onRetry: fn() },
				},
			],
		},
	},
	play: async ({ canvas }) => {
		const [healthy, refused] = canvas.getAllByRole("listitem");
		await expect(within(healthy).getByText(/Last synced/u)).toBeVisible();
		await expect(within(refused).getByRole("link", { name: /replace/u })).toBeVisible();
		await expect(within(refused).getByText("We could not check sync status")).toBeVisible();
	},
});
