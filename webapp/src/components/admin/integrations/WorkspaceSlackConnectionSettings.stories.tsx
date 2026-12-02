import type { Meta, StoryObj } from "@storybook/react-vite";
import { useState } from "react";
import { expect, fn, screen, waitFor, within } from "storybook/test";

import {
	expectPendingKeepsFocus,
	openConfirmByKeyboard,
	standInRequest,
} from "@/stories/confirm-by-keyboard";
import { expectDismissed, expectSettledVisible } from "@/stories/overlay";
import { expectGenuinelyDisabled } from "@/test/controls";

import { WorkspaceSlackConnectionSettings } from "./WorkspaceSlackConnectionSettings";

const onReconnect = fn();
const onDisconnect = fn(async () => undefined);
const onRejectedDisconnect = fn(async () => {
	throw new Error("Slack did not answer");
});

const onRetryScopes = fn();

const connected = {
	state: "connected",
	scopeCheck: { state: "checked", missingScopes: [] },
	onReconnect,
	isReconnecting: false,
	onDisconnect,
	isDisconnecting: false,
} as const;

const meta = {
	component: WorkspaceSlackConnectionSettings,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: connected,
} satisfies Meta<typeof WorkspaceSlackConnectionSettings>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Default: Story = {
	args: connected,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Disconnect Slack…" }));
		const dialog = await screen.findByRole("alertdialog", { name: "Disconnect Slack?" });
		await expectSettledVisible(dialog);
		await expect(onDisconnect).not.toHaveBeenCalled();
		await userEvent.click(within(dialog).getByRole("button", { name: "Disconnect Slack" }));
		await expect(onDisconnect).toHaveBeenCalledOnce();
		await expectDismissed("alertdialog");
	},
};

/**
 * The page's part: the disconnect runs, and the page reads Slack as disconnected before the request
 * resolves. The connected controls and the open dialog leave together.
 */
function DisconnectThatEnds({ request }: { request: () => Promise<void> }) {
	const [state, setState] = useState<"connected" | "disconnecting" | "disconnected">("connected");
	if (state === "disconnected") {
		return (
			<WorkspaceSlackConnectionSettings
				state="disconnected"
				onConnect={fn()}
				isConnecting={false}
			/>
		);
	}
	return (
		<WorkspaceSlackConnectionSettings
			{...connected}
			isDisconnecting={state === "disconnecting"}
			onDisconnect={async () => {
				setState("disconnecting");
				await request();
				await standInRequest();
				setState("disconnected");
			}}
		/>
	);
}

/**
 * Disconnecting from the keyboard. Escape closes only the confirmation. A confirmed disconnect keeps
 * focus on the action while it runs. Then the connected controls leave, and focus goes to the card's
 * heading, above Connect Slack workspace, not to the page.
 */
export const DisconnectByKeyboard: Story = {
	parameters: { chromatic: { disableSnapshot: true } },
	render: () => <DisconnectThatEnds request={onDisconnect} />,
	play: async ({ canvas, userEvent }) => {
		const dialog = await openConfirmByKeyboard(
			canvas.getByRole("button", { name: "Disconnect Slack…" }),
			"Disconnect Slack?",
		);
		await userEvent.tab();
		await expect(within(dialog).getByRole("button", { name: "Disconnect Slack" })).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(onDisconnect).toHaveBeenCalledOnce();
		await expectPendingKeepsFocus(dialog, "Disconnecting…");

		await waitFor(async () =>
			expect(canvas.getByRole("heading", { name: "Slack integration" })).toHaveFocus(),
		);
		await expect(screen.queryByRole("alertdialog")).toBeNull();
		await expect(canvas.getByRole("button", { name: /Connect Slack workspace/u })).toBeVisible();
	},
};

/** A disconnect that fails keeps the dialog open, so the admin can try again from where they were. */
export const DisconnectRejected: Story = {
	args: { ...connected, onDisconnect: onRejectedDisconnect },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Disconnect Slack…" }));
		const dialog = await screen.findByRole("alertdialog", { name: "Disconnect Slack?" });
		await expectSettledVisible(dialog);
		await userEvent.click(within(dialog).getByRole("button", { name: "Disconnect Slack" }));
		await expect(onRejectedDisconnect).toHaveBeenCalledOnce();
		await expect(screen.getByRole("alertdialog", { name: "Disconnect Slack?" })).toBeVisible();
	},
};

/** The server has not named the connection, so there is nothing a disconnect could act on. */
export const WithoutConnectionId: Story = {
	args: { ...connected, onDisconnect: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: /Disconnect/u })).not.toBeInTheDocument();
		await expect(canvas.getByRole("button", { name: "Reconnect Slack" })).toBeEnabled();
	},
};

export const NotConnected: Story = {
	args: { state: "disconnected", onConnect: fn(), isConnecting: false },
};

/** This instance has not enabled Slack: the card offers no install, and says why. */
export const NotEnabled: Story = {
	args: { state: "not-enabled" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Slack is not enabled on this instance")).toBeVisible();
		await expect(
			canvas.queryByRole("button", { name: /connect slack workspace/iu }),
		).not.toBeInTheDocument();
	},
};

export const Connecting: Story = {
	args: { state: "disconnected", onConnect: fn(), isConnecting: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Redirecting to Slack…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
};

/** Reconnecting replaces the token in place, so it asks for no confirmation and erases nothing. */
export const CredentialUnreadable: Story = {
	args: { ...connected, credentialsUnreadableSince: new Date("2026-09-20T08:00:00Z") },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("Token unreadable")).toBeVisible();
		await expect(canvas.queryByText("Connected")).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "Reconnect Slack" }));
		await expect(onReconnect).toHaveBeenCalledOnce();
		await expect(screen.queryByRole("alertdialog")).not.toBeInTheDocument();
		await expect(onDisconnect).not.toHaveBeenCalled();
	},
};

/**
 * A token from an authorization before Hephaestus asked for a scope lacks it until an admin reconnects,
 * so the card names the scope and makes Reconnect the main action.
 */
export const MissingScopes: Story = {
	args: { ...connected, scopeCheck: { state: "checked", missingScopes: ["reactions:write"] } },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("Permissions missing")).toBeVisible();
		await expect(canvas.getByText("reactions:write")).toBeVisible();
		// A reconnect keeps the Slack app's old scopes until the app gets the current manifest.
		await expect(
			canvas.getByRole("link", { name: "update the Slack app (opens in a new tab)" }),
		).toHaveAttribute(
			"href",
			expect.stringMatching(/\/admin\/connect-slack#create-the-slack-app$/u),
		);
		await expect(canvas.queryByText("Connected")).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "Reconnect Slack" }));
		await expect(onReconnect).toHaveBeenCalled();
	},
};

/** Until Slack answers, the card claims neither that the token can post nor that it lacks a scope. */
export const CheckingPermissions: Story = {
	args: { ...connected, scopeCheck: { state: "checking" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Checking permissions")).toBeVisible();
		await expect(canvas.queryByText("Connected")).not.toBeInTheDocument();
		await expect(canvas.queryByText(/can post in Slack/u)).not.toBeInTheDocument();
	},
};

/** A check that failed says so and can run again; it claims no missing scope. */
export const PermissionCheckFailed: Story = {
	args: {
		...connected,
		scopeCheck: { state: "failed", onRetry: onRetryScopes, isRetrying: false },
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("Permissions unknown")).toBeVisible();
		await expect(canvas.queryByText("Connected")).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "Check again" }));
		await expect(onRetryScopes).toHaveBeenCalledOnce();
	},
};

export const PermissionCheckRetrying: Story = {
	args: {
		...connected,
		scopeCheck: { state: "failed", onRetry: onRetryScopes, isRetrying: true },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Checking…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
};

/** While the page leaves for Slack, neither action can start a second request. */
export const Reconnecting: Story = {
	args: {
		...connected,
		credentialsUnreadableSince: new Date("2026-09-20T08:00:00Z"),
		isReconnecting: true,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Redirecting to Slack…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expectGenuinelyDisabled(canvas.getByRole("button", { name: "Disconnect Slack…" }));
	},
};
