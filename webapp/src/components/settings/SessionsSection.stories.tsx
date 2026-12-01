import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { storySessions } from "@/stories/sessions-story-mock-data";

import { SessionsSection, type SessionsState } from "./SessionsSection";

const ready: Extract<SessionsState, { status: "ready" }> = {
	status: "ready",
	sessions: storySessions,
	revokingJti: null,
	revokingOthers: false,
	onRevoke: fn(),
	onRevokeOthers: fn(),
};

const meta = preview.meta({
	component: SessionsSection,
	parameters: { layout: "centered" },
	args: { state: ready },
	tags: ["autodocs"],
});

/** The current device, two other browsers and a browser extension. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("listitem", { name: "Browser extension in Chrome on macOS" }),
		).toBeVisible();
		const current = canvas.getByRole("listitem", { name: "Chrome on macOS" });
		await expect(within(current).getByText("This device")).toBeVisible();
		await expect(within(current).getByRole("button", { name: "Current session" })).toBeDisabled();
		await expect(canvas.getByRole("listitem", { name: "MCP client" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Sign out 4 other sessions" })).toBeEnabled();
	},
});

/** Only the session being revoked waits; every other row stays actionable. */
export const Revoking = meta.story({
	args: { state: { ...ready, revokingJti: "sess-other-002" } },
	play: async ({ canvas }) => {
		const revoking = canvas.getByRole("listitem", { name: "Firefox on Linux" });
		await expect(
			within(revoking).getByRole("button", { name: "Sign out Firefox on Linux" }),
		).toHaveAttribute("aria-disabled", "true");
		const other = canvas.getByRole("listitem", { name: "Safari on iOS" });
		await expect(
			within(other).getByRole("button", { name: "Sign out Safari on iOS" }),
		).toBeEnabled();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "Loading sessions…" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
		await expect(canvas.queryByText("No active sessions found.")).toBeNull();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

/** No other device to sign out, so there is no button for it. */
export const Empty = meta.story({
	args: { state: { ...ready, sessions: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No active sessions found.")).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

export const ErrorState = meta.story({
	args: {
		state: {
			status: "error",
			error: { detail: "The session store is unavailable." },
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not load your sessions");
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeVisible();
	},
});
