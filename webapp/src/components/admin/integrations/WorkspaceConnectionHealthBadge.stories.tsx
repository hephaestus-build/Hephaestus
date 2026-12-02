import type { Meta, StoryObj } from "@storybook/react";
import { expect } from "storybook/test";

import { WorkspaceConnectionHealthBadge } from "./WorkspaceConnectionHealthBadge";

/**
 * The single rendering of a connection's derived health. Word + colour (never colour alone), with
 * `role="status"`/`aria-live` so a transition is announced. A running job supersedes a stale
 * last-failed health via `isSyncing`, so the badge reads "Syncing" rather than a misleading "Failed".
 * The wire enum (`HEALTHY`/`DEGRADED`/…) is never shown — only the humanised label, and "Healthy"
 * only once a sync has succeeded.
 */
const meta = {
	component: WorkspaceConnectionHealthBadge,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: { health: "HEALTHY", synced: true, isSyncing: false },
	argTypes: {
		health: {
			control: "select",
			options: ["PENDING", "HEALTHY", "DEGRADED", "FAILED", "SUSPENDED"],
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
} satisfies Meta<typeof WorkspaceConnectionHealthBadge>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Healthy: Story = {
	args: { health: "HEALTHY" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("Healthy");
	},
};

/**
 * Connected, with no sync succeeded yet. The server already reports `HEALTHY` because nothing has
 * failed. The badge says neither "Healthy", which claims a sync, nor "Connected", which the Slack
 * page keeps for its bot token.
 */
export const NotSyncedYet: Story = {
	args: { health: "HEALTHY", synced: false },
	play: async ({ canvas }) => {
		const badge = canvas.getByRole("status");
		await expect(badge).toHaveTextContent("Not synced yet");
		await expect(badge).toHaveAttribute("aria-label", "Connection health: Not synced yet");
		await expect(badge).not.toHaveTextContent(/healthy|connected/iu);
		// Never the success tone: nothing has been verified yet.
		await expect(badge.className).not.toMatch(/\btext-success\b/u);
	},
};
export const Pending: Story = { args: { health: "PENDING" } };
export const Degraded: Story = { args: { health: "DEGRADED" } };
export const Failed: Story = { args: { health: "FAILED" } };
export const Suspended: Story = { args: { health: "SUSPENDED" } };

/**
 * The documented override: a live job wins over a stale FAILED health, so the badge reads
 * "Syncing" — the wire health is not what the admin sees while a run is in flight.
 */
export const Syncing: Story = {
	args: { health: "FAILED", isSyncing: true },
	play: async ({ canvas }) => {
		const badge = canvas.getByRole("status");
		await expect(badge).toHaveTextContent("Syncing");
		await expect(badge).toHaveAttribute("aria-label", "Connection health: Syncing");
		await expect(badge).not.toHaveTextContent("Failed");
	},
};
