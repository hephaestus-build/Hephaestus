import { useState } from "react";
import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import {
	expectPendingKeepsFocus,
	openConfirmByKeyboard,
	standInRequest,
} from "@/stories/confirm-by-keyboard";
import { expectDismissed, expectSettledVisible } from "@/stories/overlay";
import { expectNoOverflowingElement } from "@/stories/reflow";
import { daysAfter } from "@/stories/story-clock";
import { expectGenuinelyDisabled } from "@/test/controls";

import { DISCONNECT_EFFECTS, exampleDisconnectTarget } from "./disconnect-fixtures";
import {
	WorkspaceSlackConnectionSettings,
	type WorkspaceSlackConnectionSettingsProps,
} from "./WorkspaceSlackConnectionSettings";

const target = exampleDisconnectTarget("SLACK", "Slack");
const onReconnect = fn();
const onDisconnect = fn();
const onRetryScopes = fn();

const onConnect = fn();
const onEraseNow = fn();

const removed = {
	state: "disconnected",
	onConnect,
	pending: false,
	erasure: {
		eraseAfter: daysAfter(6),
		target: { ...target, etag: '"4"' },
		effects: { ...DISCONNECT_EFFECTS.SLACK, atProvider: [] },
		onEraseNow,
		pending: false,
	},
} satisfies WorkspaceSlackConnectionSettingsProps;

const connected = {
	state: "connected",
	scopeCheck: {
		status: "ready",
		accepted: true,
		missingScopes: [],
		pending: false,
		onRetry: onRetryScopes,
	},
	onReconnect,
	reconnectPending: false,
	disconnectTarget: target,
	disconnectEffects: DISCONNECT_EFFECTS.SLACK,
	onDisconnect,
	disconnectPending: false,
} as const;

const meta = preview.meta({
	component: WorkspaceSlackConnectionSettings,
	parameters: { layout: "centered" },
});

export const AppUnavailable = meta.story({
	args: { ...connected, appUnavailable: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Disconnect Slack…" })).toBeEnabled();
		await expect(canvas.queryByRole("button", { name: "Reconnect Slack" })).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Check connection" })).toBeNull();
	},
});

export const Default = meta.story({
	args: connected,
	play: async ({ canvas, userEvent }) => {
		// An installed app is not invited to install.
		await expect(canvas.getByRole("heading", { name: "Slack app" })).toBeVisible();
		await expect(canvas.queryByText(/^Direct messages continue/u)).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Disconnect Slack…" }));
		const dialog = await screen.findByRole("alertdialog", { name: "Disconnect Slack?" });
		await expectSettledVisible(dialog);
		await expect(
			within(dialog).getByText("Questions asked in Slack and their answers"),
		).toBeVisible();
		await expect(onDisconnect).not.toHaveBeenCalled();
		await userEvent.click(within(dialog).getByRole("button", { name: "Disconnect Slack" }));
		await expect(onDisconnect).toHaveBeenCalledOnce();
		await expectDismissed("alertdialog");
	},
});

export const CheckConnection = meta.story({
	args: connected,
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText(/The connection check sends no messages/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Check connection" }));
		await expect(onRetryScopes).toHaveBeenCalledOnce();
		await expect(onReconnect).not.toHaveBeenCalled();
		await expect(onDisconnect).not.toHaveBeenCalled();
	},
});

export const CheckingAgain = meta.story({
	args: { ...connected, scopeCheck: { ...connected.scopeCheck, pending: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Checking…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/**
 * The page's part: the disconnect runs, then the page reads Slack as disconnected and the connected
 * controls leave.
 */
function DisconnectThatEnds() {
	const [state, setState] = useState<"connected" | "disconnecting" | "disconnected">("connected");
	if (state === "disconnected") {
		return (
			<WorkspaceSlackConnectionSettings state="disconnected" onConnect={fn()} pending={false} />
		);
	}
	return (
		<WorkspaceSlackConnectionSettings
			{...connected}
			disconnectPending={state === "disconnecting"}
			onDisconnect={(resource) => {
				onDisconnect(resource);
				setState("disconnecting");
				void standInRequest().then(() => setState("disconnected"));
			}}
		/>
	);
}

/**
 * Disconnecting from the keyboard. Escape closes only the confirmation. A confirm closes it too, and
 * the button keeps focus while the disconnect runs. Then the connected controls leave, and focus goes
 * to the card's heading, above Connect Slack workspace, not to the page.
 */
export const DisconnectByKeyboard = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	render: () => <DisconnectThatEnds />,
	play: async ({ canvas, canvasElement, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: "Disconnect Slack…" });
		const dialog = await openConfirmByKeyboard(trigger, "Disconnect Slack?");
		await userEvent.tab();
		await expect(within(dialog).getByRole("button", { name: "Disconnect Slack" })).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(onDisconnect).toHaveBeenCalledOnce();
		await expectDismissed("alertdialog");
		await waitFor(async () => expect(trigger).toHaveFocus());
		await expectPendingKeepsFocus(canvasElement, "Disconnecting…");

		await waitFor(async () =>
			expect(canvas.getByRole("heading", { name: "Slack integration" })).toHaveFocus(),
		);
		await expect(canvas.getByRole("button", { name: /Connect Slack workspace/u })).toBeVisible();
	},
});

/** The server has not named the connection, so there is nothing a disconnect could act on. */
export const WithoutConnectionId = meta.story({
	args: { ...connected, disconnectTarget: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: /Disconnect/u })).not.toBeInTheDocument();
		await expect(canvas.getByRole("button", { name: "Reconnect Slack" })).toBeEnabled();
	},
});

export const NotConnected = meta.story({
	args: { state: "disconnected", onConnect, pending: false },
	play: async ({ canvas, userEvent }) => {
		await expect(
			canvas.getByText(/^Direct messages continue your personal conversation/u),
		).toBeVisible();
		await expect(
			canvas.getByRole("link", { name: /Set up the Slack app for your team/u }),
		).toHaveAttribute(
			"href",
			expect.stringMatching(/\/admin\/connect-slack#create-the-slack-app$/u),
		);
		await userEvent.click(canvas.getByRole("button", { name: "Connect Slack workspace" }));
		await expect(onConnect).toHaveBeenCalledOnce();
	},
});

/**
 * Someone removed the app in Slack. The card names the erasure date and both ways out: connect the same
 * Slack workspace again, or erase the data now, which asks first.
 */
export const RemovedInSlack = meta.story({
	args: removed,
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText(/^Slack data is erased on /u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Connect Slack workspace" }));
		await expect(onConnect).toHaveBeenCalledOnce();
		await userEvent.click(canvas.getByRole("button", { name: "Erase now…" }));
		const dialog = await screen.findByRole("alertdialog", { name: "Erase Slack data now?" });
		await expectSettledVisible(dialog);
		await expect(
			within(dialog).getByText("Questions asked in Slack and their answers"),
		).toBeVisible();
		await expect(onEraseNow).not.toHaveBeenCalled();
		await userEvent.click(within(dialog).getByRole("button", { name: "Erase Slack data" }));
		await expect(onEraseNow).toHaveBeenCalledOnce();
		await expect(onEraseNow).toHaveBeenCalledWith({ ...target, etag: '"4"' });
		await expectDismissed("alertdialog");
	},
});

/** The page's part: the data is erased, and the page reads no date before the request resolves. */
function ErasureThatEnds() {
	const [state, setState] = useState<"waiting" | "erasing" | "erased">("waiting");
	return (
		<WorkspaceSlackConnectionSettings
			{...removed}
			erasure={
				state === "erased"
					? undefined
					: {
							...removed.erasure,
							pending: state === "erasing",
							onEraseNow: (resource) => {
								onEraseNow(resource);
								setState("erasing");
								void standInRequest().then(() => setState("erased"));
							},
						}
			}
		/>
	);
}

/** Erasing from the keyboard. The dialog closes at once. Then the notice and its button leave, and focus goes to the card's heading. */
export const EraseNowByKeyboard = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	render: () => <ErasureThatEnds />,
	play: async ({ canvas, canvasElement, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: "Erase now…" });
		const dialog = await openConfirmByKeyboard(trigger, "Erase Slack data now?");
		await userEvent.tab();
		await expect(within(dialog).getByRole("button", { name: "Erase Slack data" })).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(onEraseNow).toHaveBeenCalledOnce();
		await expectDismissed("alertdialog");
		await waitFor(async () => expect(trigger).toHaveFocus());
		await expectPendingKeepsFocus(canvasElement, "Erasing…");

		await waitFor(async () =>
			expect(canvas.getByRole("heading", { name: "Slack integration" })).toHaveFocus(),
		);
		await expect(canvas.queryByText(/^Slack data is erased on /u)).toBeNull();
	},
});

/** The erasure is due and not finished, so nothing can connect yet and the card offers no action. */
export const Erasing = meta.story({
	args: { state: "erasing" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hephaestus is still erasing the data")).toBeVisible();
		await expect(canvas.queryByRole("button")).not.toBeInTheDocument();
	},
});

/** The card cuts off what does not fit, so the page itself never gets too wide: each element is measured. */
export const RemovedInSlackNarrow = meta.story({
	args: removed,
	globals: { viewport: { value: "reflow" } },
	parameters: { layout: "padded", chromatic: { viewports: [320] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Erase now…" })).toBeVisible();
		await expectNoOverflowingElement();
	},
});

/** Slack was turned off on the instance while data waits: an admin cannot erase it earlier, so the card offers no erasure. */
export const RemovedAndNotEnabled = meta.story({
	args: { state: "not-enabled", eraseAfter: daysAfter(6) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/^Slack data is erased on /u)).toBeVisible();
		await expect(canvas.queryByRole("button")).not.toBeInTheDocument();
	},
});

/** This instance has not enabled Slack: the card offers no install, and says why. */
export const NotEnabled = meta.story({
	args: { state: "not-enabled" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Slack is not enabled on this instance")).toBeVisible();
		await expect(
			canvas.queryByRole("button", { name: /connect slack workspace/iu }),
		).not.toBeInTheDocument();
	},
});

/** The server offers nothing that this build knows: the card says what Slack is for and offers no action. */
export const NoAction = meta.story({
	args: { state: "no-action" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Slack integration")).toBeVisible();
		await expect(canvas.queryByRole("button")).not.toBeInTheDocument();
	},
});

const UNREADABLE = { type: "CREDENTIAL_UNREADABLE", action: "RECONNECT" };

export const Connecting = meta.story({
	args: { state: "disconnected", onConnect: fn(), pending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Redirecting to Slack…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** Reconnecting replaces the token in place, so it asks for no confirmation and erases nothing. */
export const CredentialUnreadable = meta.story({
	args: { ...connected, problem: UNREADABLE },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("Token unreadable")).toBeVisible();
		await expect(canvas.queryByText("Connected")).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "Reconnect Slack" }));
		await expect(onReconnect).toHaveBeenCalledOnce();
		await expect(screen.queryByRole("alertdialog")).not.toBeInTheDocument();
		await expect(onDisconnect).not.toHaveBeenCalled();
	},
});

export const CredentialRefused = meta.story({
	args: { ...connected, problem: { type: "CREDENTIAL_REFUSED", action: "RECONNECT" } },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("Token not confirmed")).toBeVisible();
		await expect(
			canvas.getByText(
				/This alone erases nothing\. Messages are still deleted when their retention period ends\. If someone removed the app in Slack, select Disconnect Slack.*If the app is still installed, allow the IP address/u,
			),
		).toBeVisible();
		await expect(canvas.queryByText("Connected")).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "Reconnect Slack" }));
		await expect(onReconnect).toHaveBeenCalled();
	},
});

/** Slack refuses the token in this check, before the server names it as a problem of the connection. */
export const CheckRefusesToken = meta.story({
	args: { ...connected, scopeCheck: { ...connected.scopeCheck, accepted: false } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Token not confirmed")).toBeVisible();
		await expect(canvas.queryByText("Connected")).not.toBeInTheDocument();
	},
});

/**
 * A token from an authorization before Hephaestus asked for a scope lacks it until an admin reconnects,
 * so the card names the scope and makes Reconnect the main action.
 */
export const MissingScopes = meta.story({
	args: {
		...connected,
		scopeCheck: { ...connected.scopeCheck, missingScopes: ["reactions:write"] },
	},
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
});

/** Until Slack answers, the card claims neither that the token can post nor that it lacks a scope. */
export const CheckingPermissions = meta.story({
	args: { ...connected, scopeCheck: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Checking permissions")).toBeVisible();
		await expect(canvas.queryByText("Connected")).not.toBeInTheDocument();
		await expect(canvas.queryByText(/Slack confirmed/u)).not.toBeInTheDocument();
	},
});

/** A check that failed says so and can run again; it claims no missing scope. */
export const PermissionCheckFailed = meta.story({
	args: {
		...connected,
		scopeCheck: { status: "error", error: { status: 503 }, onRetry: onRetryScopes, pending: false },
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("Permissions unknown")).toBeVisible();
		await expect(canvas.queryByText("Connected")).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "Check connection" }));
		await expect(onRetryScopes).toHaveBeenCalledOnce();
	},
});

/** The most buttons that the card ever has, at the width of a small phone. */
export const PermissionCheckFailedNarrow = meta.story({
	args: {
		...connected,
		scopeCheck: { status: "error", error: { status: 503 }, onRetry: onRetryScopes, pending: false },
	},
	globals: { viewport: { value: "reflow" } },
	parameters: { layout: "padded", chromatic: { viewports: [320] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Check connection" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Disconnect Slack…" })).toBeVisible();
		await expectNoOverflowingElement();
	},
});

export const PermissionCheckRetrying = meta.story({
	args: {
		...connected,
		scopeCheck: { status: "error", error: { status: 503 }, onRetry: onRetryScopes, pending: true },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Checking…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** While the page leaves for Slack, neither action can start a second request. */
export const Reconnecting = meta.story({
	args: {
		...connected,
		problem: UNREADABLE,
		reconnectPending: true,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Redirecting to Slack…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expectGenuinelyDisabled(canvas.getByRole("button", { name: "Disconnect Slack…" }));
	},
});
