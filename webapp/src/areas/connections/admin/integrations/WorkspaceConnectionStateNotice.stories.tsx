import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { ApplyAlertUpdate, expectAlertUpdate } from "@/stories/alert-update";

import { daysBefore } from "@/stories/story-clock";

import { WorkspaceConnectionStateNotice } from "./WorkspaceConnectionStateNotice";

/**
 * The one place a non-ACTIVE connection state, or a stored credential the server cannot read, is
 * explained.
 *
 * Every integration shares this component, so the states read identically wherever they appear.
 * UNINSTALLED means *nothing is syncing*, so it warrants a warning.
 */
const meta = preview.meta({
	component: WorkspaceConnectionStateNotice,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { displayName: "Slack" },
});

/** The app was removed — a warning, because sync has stopped. */
export const Uninstalled = meta.story({
	args: { connectionState: "UNINSTALLED" },
	play: async ({ canvas }) => {
		canvas.getByText(/the app was removed/iu);
		canvas.getByText(/reconnect to resume/iu);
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

/** The webhook posts to another address: a move needs a confirmation, and only an unused webhook is deleted. */
export const WebhookAtOtherAddress = meta.story({
	args: { connectionState: "ACTIVE", webhookAtOtherAddress: true, displayName: "GitLab" },
	play: async ({ canvas }) => {
		const notice = canvas.getByText(/another address of Hephaestus/iu);
		await expect(notice).toHaveTextContent("ask an instance admin to confirm the move");
		await expect(notice).toHaveTextContent(
			"no other Hephaestus uses the webhook, delete it in GitLab",
		);
	},
});

export const ConnectionFailure = meta.story({
	args: { connectionState: "ACTIVE", displayName: "GitLab", webhookFailure: "CONNECTION_ERROR" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/check the webhook address and certificate/iu)).toBeVisible();
	},
});

export const HttpFailure = meta.story({
	args: { connectionState: "ACTIVE", displayName: "GitLab", webhookFailure: "HTTP_ERROR" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/unsuccessful HTTP status/iu)).toBeVisible();
	},
});

export const DeliveryRecovers = meta.story({
	args: { connectionState: "ACTIVE", displayName: "GitLab", webhookFailure: "HTTP_ERROR" },
	render: (args) => (
		<ApplyAlertUpdate>
			{(updated) => (
				<WorkspaceConnectionStateNotice
					{...args}
					webhookFailure={updated ? undefined : args.webhookFailure}
				/>
			)}
		</ApplyAlertUpdate>
	),
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText(/failed webhook delivery/iu)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Apply update" }));
		await expect(canvas.queryByText(/failed webhook delivery/iu)).not.toBeInTheDocument();
	},
});

/** The same states, worded for a different integration — one component, one vocabulary. */
export const UninstalledOutline = meta.story({
	args: { connectionState: "UNINSTALLED", displayName: "Outline" },
	play: async ({ canvas }) => {
		canvas.getByText(/outline was uninstalled from this workspace/iu);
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
export const CredentialUnreadableWhileUninstalled = meta.story({
	args: {
		connectionState: "UNINSTALLED",
		credentialsUnreadableSince: daysBefore(2),
	},
	play: async ({ canvas }) => {
		canvas.getByText(/the stored token cannot be read/iu);
		await expect(canvas.getByText(/the app was removed/iu)).toBeVisible();
	},
});

/** An active connection keeps a region ready for a change that needs attention. */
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

export const ConnectionChanges = meta.story({
	args: { displayName: "GitLab" },
	render: (args) => (
		<ApplyAlertUpdate>
			{(updated) => (
				<WorkspaceConnectionStateNotice
					{...args}
					connectionState={updated ? "UNINSTALLED" : "ACTIVE"}
					credentialsUnreadableSince={updated ? daysBefore(2) : undefined}
					webhookUnavailable={updated}
				/>
			)}
		</ApplyAlertUpdate>
	),
	play: async ({ canvas, userEvent }) => {
		const region = canvas.getByRole("status");
		await expectAlertUpdate(canvas, "The app was removed", async () =>
			userEvent.click(canvas.getByRole("button", { name: "Apply update" })),
		);
		await expect(region).toHaveTextContent("The stored token cannot be read");
		await expect(region).toHaveTextContent("New work shows only after a sync");
	},
});
