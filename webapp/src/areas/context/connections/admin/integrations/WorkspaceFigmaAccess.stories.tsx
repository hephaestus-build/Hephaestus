import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { WorkspaceFigmaAccess } from "./WorkspaceFigmaAccess";

const onConnect = fn();
const onReconnect = fn();

const connected = {
	state: "connected",
	onReconnect,
	reconnectPending: false,
	disconnectPending: false,
} as const;

/**
 * The Figma account of a workspace. Figma signs the admin in on its own page, so each step here
 * leaves for Figma. `WorkspaceFigmaConnection` shows the section in its level.
 */
const meta = preview.meta({
	component: WorkspaceFigmaAccess,
	parameters: { layout: "centered" },
});

export const NotConnected = meta.story({
	args: { state: "disconnected", onConnect, pending: false },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("heading", { name: "Connect Figma" })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Connect Figma" }));
		await expect(onConnect).toHaveBeenCalledOnce();
	},
});

/** The sign-in page of Figma is on its way. */
export const Connecting = meta.story({
	args: { state: "disconnected", onConnect, pending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Redirecting to Figma…" })).toBeVisible();
	},
});

/** A connected account needs nothing. The reconnect is there for a new sign-in with the same account. */
export const Connected = meta.story({
	args: connected,
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("heading", { name: "Figma account" })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Reconnect Figma" }));
		await expect(onReconnect).toHaveBeenCalledOnce();
	},
});

/** Figma refuses the stored token, so the reconnect is the main step. */
export const MustReconnect = meta.story({
	args: { ...connected, mustReconnect: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Reconnect Figma" })).toBeEnabled();
	},
});

export const Reconnecting = meta.story({
	args: { ...connected, reconnectPending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Redirecting to Figma…" })).toBeVisible();
	},
});

/** A disconnect runs, so a reconnect cannot start. */
export const Disconnecting = meta.story({
	args: { ...connected, disconnectPending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Reconnect Figma" })).toBeDisabled();
	},
});

/** This instance has not enabled Figma: the section says who can, and offers no step. */
export const NotEnabled = meta.story({
	args: { state: "not-enabled" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Figma is not enabled on this instance")).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

/** The data of an ended connection is still here, so nothing can connect yet. */
export const Erasing = meta.story({
	args: { state: "erasing" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hephaestus is still erasing the data")).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

/** The server offers no step that this build knows. */
export const NoAction = meta.story({
	args: { state: "no-action" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Figma account" })).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});
