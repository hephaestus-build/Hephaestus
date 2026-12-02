import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { daysBefore } from "@/stories/story-clock";

import { WorkspaceConnectionStateNotice } from "./WorkspaceConnectionStateNotice";

/**
 * The one place a non-ACTIVE connection state, or a stored credential the server cannot read, is
 * explained.
 *
 * Every integration shares this component, so the states read identically wherever they appear.
 * Severity is graded on consequence, not on enum: SUSPENDED and UNINSTALLED mean *nothing is syncing*
 * and warrant a warning; PENDING resolves on its own and stays plain.
 */
const meta = preview.meta({
	component: WorkspaceConnectionStateNotice,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { displayName: "Slack" },
});

/** Setup is still finishing. Nothing is owed, so this states the fact and doesn't shout. */
export const Pending = meta.story({
	args: { connectionState: "PENDING" },
	play: async ({ canvas }) => {
		canvas.getByText(/finishing setup/iu);
		await expect(canvas.queryByText(/slack is pending/iu)).not.toBeInTheDocument();
	},
});

/** The provider suspended the connection — a warning, because sync has stopped. */
export const Suspended = meta.story({
	args: { connectionState: "SUSPENDED" },
	play: async ({ canvas }) => {
		canvas.getByText(/syncing is paused/iu);
		canvas.getByText(/reconnect to resume/iu);
	},
});

/** The app was removed upstream. */
export const Uninstalled = meta.story({
	args: { connectionState: "UNINSTALLED" },
	play: async ({ canvas }) => {
		canvas.getByText(/the app was removed/iu);
		await expect(canvas.queryByText(/slack is uninstalled/iu)).not.toBeInTheDocument();
	},
});

/** GitLab refused every webhook, so the connection is live but changes wait for a sync. */
export const WebhookUnavailable = meta.story({
	args: { connectionState: "ACTIVE", webhookUnavailable: true, displayName: "GitLab" },
	play: async ({ canvas }) => {
		canvas.getByText(/new work shows only after a sync/iu);
		canvas.getByText(/maintainer role on its projects/iu);
	},
});

/** The same states, worded for a different integration — one component, one vocabulary. */
export const SuspendedOutline = meta.story({
	args: { connectionState: "SUSPENDED", displayName: "Outline" },
	play: async ({ canvas }) => {
		canvas.getByText(/outline was suspended by the provider/iu);
	},
});

/**
 * The credential was written with a key the server no longer has. The connection is ACTIVE, so this
 * is the only notice; it says what happened and what replaces the token.
 */
export const CredentialUnreadable = meta.story({
	args: { connectionState: "ACTIVE", credentialsUnreadableSince: daysBefore(2) },
	play: async ({ canvas }) => {
		canvas.getByText(/the stored token cannot be read/iu);
		await expect(canvas.getByText(/the connection’s page says how to replace it/iu)).toBeVisible();
		// Restoring a key is the operator's work, so the notice opens the procedure in the admin guide.
		await expect(
			canvas.getByRole("link", {
				name: "restore the key that encrypted the token (opens in a new tab)",
			}),
		).toHaveAttribute(
			"href",
			expect.stringMatching(
				/\/admin\/credential-key-rotation#a-credential-the-running-key-cannot-read$/u,
			),
		);
	},
});

/** Both conditions at once: the state notice follows the credential notice, each in its own words. */
export const CredentialUnreadableWhileSuspended = meta.story({
	args: {
		connectionState: "SUSPENDED",
		credentialsUnreadableSince: daysBefore(2),
	},
	play: async ({ canvas }) => {
		canvas.getByText(/the stored token cannot be read/iu);
		await expect(canvas.getByText(/syncing is paused/iu)).toBeVisible();
	},
});

/** ACTIVE has nothing to explain, so the notice renders nothing at all. */
export const Active = meta.story({
	args: { connectionState: "ACTIVE" },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("alert")).not.toBeInTheDocument();
	},
});

/** No connection at all — also nothing to explain. */
export const NoConnection = meta.story({
	args: { connectionState: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("alert")).not.toBeInTheDocument();
	},
});
