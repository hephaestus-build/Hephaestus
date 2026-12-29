import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { daysAfter, daysBefore } from "@/stories/story-clock";

import { WorkspaceMcpClientGrantsSection } from "./WorkspaceMcpClientGrantsSection";

const grant = {
	id: "8a1f6c3e-2b47-4d55-9f0e-1c2d3e4f5a6b",
	clientHost: "claude.ai",
	clientName: "Claude Code",
	approvedBy: "Octo Cat",
	scopes: ["practices:read"],
	approvedAt: daysBefore(3),
	passkeyBacked: false,
	lastUsedAt: daysBefore(1),
	expiresAt: daysAfter(89),
};

const meta = preview.meta({
	component: WorkspaceMcpClientGrantsSection,
	args: { state: { status: "ready" }, grants: [grant], onRevoke: fn() },
});

export const Connected = meta.story({
	play: async ({ canvas, args, userEvent }) => {
		await expect(canvas.getByText(/Disconnect ends this connection immediately/u)).toBeVisible();
		await expect(canvas.getByText("Read practices and reviews")).toBeVisible();
		await expect(canvas.getByText(/Last used .* at /u)).toBeVisible();
		await expect(canvas.getByText(/Expires .* if unused/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Disconnect claude.ai" }));
		await expect(args.onRevoke).toHaveBeenCalledWith(grant.id);
	},
});

/** A client that may change the configuration says so, so the admin knows what disconnecting it stops. */
export const MayChange = meta.story({
	args: { grants: [{ ...grant, scopes: ["practices:read", "practices:write"] }] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Read practices and reviews")).toBeVisible();
		await expect(canvas.getByText("Change practices")).toBeVisible();
	},
});

export const MayPublish = meta.story({
	args: { grants: [{ ...grant, scopes: ["practices:write", "practices:publish"] }] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Read practices and reviews")).toBeVisible();
		await expect(canvas.getByText("Change practices")).toBeVisible();
		await expect(canvas.getByText("Publish and use practice versions")).toBeVisible();
		await expect(canvas.getByRole("button", { name: /Disconnect/u })).toBeEnabled();
	},
});

/** In a workspace that requires an admin passkey, the list says that a passkey confirmed the approval. */
export const ConfirmedWithPasskey = meta.story({
	args: {
		grants: [
			{
				...grant,
				scopes: ["practices:read", "practices:write"],
				approvedAt: daysBefore(40),
				passkeyBacked: true,
			},
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Verified with a passkey/u)).toBeVisible();
	},
});

/** A grant from before last use was recorded shows only when it lapses. */
export const LastUseUnknown = meta.story({
	args: { grants: [{ ...grant, lastUsedAt: undefined }] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/Last used/u)).toBeNull();
		await expect(canvas.getByText(/Expires .* if unused/u)).toBeVisible();
	},
});

export const SameHost = meta.story({
	args: {
		grants: [
			grant,
			{ ...grant, id: "969a62e5-2d55-442a-881d-ac8d5495a977", scopes: ["practices:publish"] },
		],
	},
	play: async ({ canvas, args, userEvent }) => {
		await expect(canvas.getAllByText("Read practices and reviews")).toHaveLength(1);
		await userEvent.click(
			canvas.getByRole("button", { name: /Disconnect claude.ai, connection 2 of 2/u }),
		);
		await expect(args.onRevoke).toHaveBeenCalledWith(args.grants[1]?.id);
	},
});

export const Empty = meta.story({
	args: { grants: [] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No connected clients")).toBeVisible();
	},
});

export const Loading = meta.story({ args: { grants: [], state: { status: "loading" } } });

export const Error = meta.story({
	args: {
		grants: [],
		state: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load the connected clients")).toBeVisible();
	},
});

/** The last grant list stays visible while a temporary outage clears. */
export const RefreshFailed = meta.story({
	args: {
		state: {
			status: "ready",
			refreshFailure: { error: { status: 503 }, pending: false, onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not refresh the connected clients")).toBeVisible();
		await expect(canvas.getByText("claude.ai")).toBeVisible();
	},
});

/** A failed disconnection keeps the list and says so. */
export const DisconnectFailed = meta.story({
	args: { revokeError: { status: 503 } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not disconnect the client")).toBeVisible();
		await expect(canvas.getByText("claude.ai")).toBeVisible();
	},
});

export const Disconnecting = meta.story({ args: { revokingId: grant.id } });
