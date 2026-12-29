import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { withStandardPage } from "@/stories/decorators";
import { withSettingsTab } from "@/stories/workspace-settings";
import { WorkspacePasskeyPolicySection } from "./WorkspacePasskeyPolicySection";

import { daysAfter, daysBefore, hoursBefore } from "@/stories/story-clock";

import { WorkspaceMcpClientGrantsSection } from "./WorkspaceMcpClientGrantsSection";

const grant = {
	id: "8a1f6c3e-2b47-4d55-9f0e-1c2d3e4f5a6b",
	clientHost: "claude.ai",
	clientName: "Claude Code",
	approvedBy: "Octo Cat",
	scopes: ["practices:read"],
	approvedAt: daysBefore(3),
	passkeyBacked: false,
	lastUsedAt: hoursBefore(2),
	expiresAt: daysAfter(4),
};

const meta = preview.meta({
	component: WorkspaceMcpClientGrantsSection,
	args: { state: { status: "ready" }, grants: [grant], onRevoke: fn() },
});

export const Connected = meta.story({
	play: async ({ canvas, args, userEvent }) => {
		const permission = canvas.getByRole("button", {
			name: "Can read practices, members, reviews and feedback",
		});
		await userEvent.click(permission);
		await expect(canvas.getByText(/the output of the steps, which can quote code/u)).toBeVisible();
		await expect(canvas.getByText(/the answers that workspace admins can read/u)).toBeVisible();
		await userEvent.click(permission);
		await expect(permission).toHaveAttribute("aria-expanded", "false");
		await expect(canvas.getByText(/Last used .*Access expires on .* if unused/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Disconnect claude.ai" }));
		await expect(args.onRevoke).toHaveBeenCalledWith(grant.id);
	},
});

/** A client that may change the configuration says so, so the admin knows what disconnecting it stops. */
export const MayChange = meta.story({
	args: { grants: [{ ...grant, scopes: ["practices:read", "practices:write"] }] },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Can read practices, members, reviews and feedback. Can change practices"),
		).toBeVisible();
	},
});

export const MayPublish = meta.story({
	args: { grants: [{ ...grant, scopes: ["practices:write", "practices:publish"] }] },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"Can read practices, members, reviews and feedback. Can change practices. Can publish and use practice versions",
			),
		).toBeVisible();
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
				lastUsedAt: hoursBefore(1),
				expiresAt: daysAfter(89),
			},
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Confirmed with a passkey/u)).toBeVisible();
	},
});

/** A grant from before last use was recorded shows only when it lapses. */
export const LastUseUnknown = meta.story({
	args: { grants: [{ ...grant, lastUsedAt: undefined }] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/Last used/u)).toBeNull();
		await expect(canvas.getByText(/Access expires on .* if unused/u)).toBeVisible();
	},
});

export const Empty = meta.story({
	args: { grants: [], address: "https://hephaestus.example/api/workspaces/acme/mcp" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No connected clients")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Copy MCP address" })).toBeVisible();
	},
});

export const Loading = meta.story({ args: { grants: [], state: { status: "loading" } } });

export const Error = meta.story({
	args: {
		grants: [],
		state: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Couldn’t load the connected clients")).toBeVisible();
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
		await expect(canvas.getByText("Couldn’t refresh the connected clients")).toBeVisible();
		await expect(canvas.getByText("claude.ai")).toBeVisible();
	},
});

/** A failed disconnection keeps the list and says so. */
export const DisconnectFailed = meta.story({
	args: { revokeError: { status: 503 } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Couldn’t disconnect the client")).toBeVisible();
		await expect(canvas.getByText("claude.ai")).toBeVisible();
	},
});

export const Disconnecting = meta.story({ args: { revokingId: grant.id } });

export const Security = meta.story({
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage, withSettingsTab("workspace-security")],
	args: { address: "https://example.org/api/workspaces/acme/mcp" },
	render: (args) => (
		<PageLayout>
			<PageHeader title="Security" />
			<WorkspacePasskeyPolicySection
				state={{
					status: "ready",
					owner: true,
					required: true,
					instanceRequired: false,
					assuranceEnforced: true,
				}}
				onChange={fn()}
			/>
			<WorkspaceMcpClientGrantsSection {...args} />
		</PageLayout>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Copy MCP address" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Disconnect claude.ai" })).toBeVisible();
	},
});
