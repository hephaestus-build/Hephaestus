import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { WorkspaceConnectionHealthBadge } from "./WorkspaceConnectionHealthBadge";

/**
 * The single rendering of a connection's derived health. Word + colour (never colour alone), with
 * `role="status"`/`aria-live` so a transition is announced. A running job supersedes a stale
 * last-failed health via `isSyncing`, so the badge reads "Syncing" rather than a misleading "Failed".
 * The wire enum (`HEALTHY`/`DEGRADED`/…) is never shown — only the humanised label, and "Healthy"
 * only once a sync has succeeded.
 */
const meta = preview.meta({
	component: WorkspaceConnectionHealthBadge,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: { health: "HEALTHY", synced: true, isSyncing: false },
	argTypes: {
		health: {
			control: "select",
			options: ["PENDING", "HEALTHY", "DEGRADED", "FAILED", "DISCONNECTED"],
			description: "Derived connection health from the unified sync status.",
		},
		synced: {
			control: "boolean",
			description:
				"Whether a sync has ever succeeded. Before one, a healthy connection reads “Not synced yet”.",
		},
		isSyncing: {
			control: "boolean",
			description: "A running job overrides the health label with “Syncing”.",
		},
	},
});

export const Healthy = meta.story({
	args: { health: "HEALTHY" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("Healthy");
	},
});

/**
 * Connected, with no sync succeeded yet. The server already reports `HEALTHY` because nothing has
 * failed. The badge says neither "Healthy", which claims a sync, nor "Connected", which the Slack
 * page keeps for its bot token.
 */
export const NotSyncedYet = meta.story({
	args: { health: "HEALTHY", synced: false },
	play: async ({ canvas }) => {
		const badge = canvas.getByRole("status");
		await expect(badge).toHaveTextContent("Not synced yet");
		await expect(badge).toHaveAttribute("aria-label", "Connection health: Not synced yet");
		await expect(badge).not.toHaveTextContent(/healthy|connected/iu);
		// Never the success tone: nothing has been verified yet.
		await expect(badge.className).not.toMatch(/\btext-success\b/u);
	},
});
export const Pending = meta.story({ args: { health: "PENDING" } });
export const Degraded = meta.story({ args: { health: "DEGRADED" } });
export const Failed = meta.story({ args: { health: "FAILED" } });
/** The connection was removed from the workspace, so nothing syncs. */
export const Disconnected = meta.story({
	args: { health: "DISCONNECTED" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("Disconnected");
	},
});

/**
 * The documented override: a live job wins over a stale FAILED health, so the badge reads
 * "Syncing" — the wire health is not what the admin sees while a run is in flight.
 */
export const Syncing = meta.story({
	args: { health: "FAILED", isSyncing: true },
	play: async ({ canvas }) => {
		const badge = canvas.getByRole("status");
		await expect(badge).toHaveTextContent("Syncing");
		await expect(badge).toHaveAttribute("aria-label", "Connection health: Syncing");
		await expect(badge).not.toHaveTextContent("Failed");
	},
});

export const AnnouncedByHeader = meta.story({
	args: { isSyncing: true, announce: false },
	play: async ({ canvas }) => {
		const badge = canvas.getByRole("status", { name: "Connection health: Syncing" });
		await expect(badge).toBeVisible();
		await expect(badge).toHaveAttribute("aria-live", "off");
	},
});
