import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { ProviderResourceCleanup } from "@/api/types.gen";

import { hoursBefore } from "@/stories/story-clock";

import { ProviderResourceCleanups } from "./ProviderResourceCleanups";

const meta = preview.meta({
	component: ProviderResourceCleanups,
	parameters: { layout: "padded" },
	args: {
		state: { status: "ready", cleanups: [] },
		onRelease: fn(async () => undefined),
	},
});

const cleanup = {
	id: "9f79394d-f5ab-4bbf-a6c7-4fde97bb8180",
	identityHash: "a".repeat(64),
	kind: "OUTLINE",
	origin: "https://outline.example.test",
	resourceType: "SUBSCRIPTION",
	resourceId: "old-subscription",
	parentId: "",
	state: "AWAITING_CONFIRMATION",
	replacementInUse: false,
	createdAt: hoursBefore(2),
	owners: [],
	release: "AVAILABLE",
} satisfies ProviderResourceCleanup;

export const Empty = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Nothing waits for cleanup.")).toBeVisible();
	},
});
export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Loading provider resource cleanup")).toBeVisible();
	},
});
export const Error = meta.story({
	args: {
		state: {
			pending: false,
			status: "error",
			error: { status: 503, detail: "The server is unavailable." },
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load provider resource cleanup")).toBeVisible();
	},
});
export const WorkspaceAdministrator = meta.story({
	args: { state: { status: "ready", cleanups: [{ ...cleanup, release: "INSTANCE_ADMIN_ONLY" }] } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: "Confirm removal" })).not.toBeInTheDocument();
		await expect(
			canvas.getByText(
				"An instance admin can release the block after confirming removal is complete.",
			),
		).toBeVisible();
	},
});
export const InstanceAdministratorOnConnection = meta.story({
	args: { state: { status: "ready", cleanups: [cleanup] } },
	play: async ({ canvas, canvasElement, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Confirm removal" }));
		const body = within(canvasElement.ownerDocument.body);
		await expect(body.getByRole("button", { name: "Release block" })).toBeDisabled();
		await userEvent.click(body.getByRole("checkbox"));
		await expect(body.getByRole("button", { name: "Release block" })).toBeEnabled();
	},
});
export const Registering = meta.story({
	args: {
		state: {
			status: "ready",
			cleanups: [{ ...cleanup, state: "REGISTERING", release: "REGISTERING" }],
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"Wait for the authorization or registration to finish before confirming its outcome.",
			),
		).toBeVisible();
	},
});
/** A newer server can withhold the release for a reason that this build does not know: the card offers no action. */
export const UnrecognizedRelease = meta.story({
	args: {
		state: {
			status: "ready",
			// @ts-expect-error A value that a newer server could send.
			cleanups: [{ ...cleanup, release: "AFTER_COOLDOWN" }],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Webhook subscription")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Confirm removal" })).not.toBeInTheDocument();
		await expect(canvas.queryByText(/release the block/u)).not.toBeInTheDocument();
	},
});
export const AuthorizationNeeded = meta.story({
	args: {
		state: {
			status: "ready",
			cleanups: [{ ...cleanup, state: "NEEDS_AUTHORIZATION", release: "INSTANCE_ADMIN_ONLY" }],
		},
	},
});
const gitLabToken = {
	...cleanup,
	kind: "GITLAB",
	origin: "https://gitlab.example.test",
	resourceType: "BOT_TOKEN",
	resourceId: undefined,
	release: "INSTANCE_ADMIN_ONLY",
} satisfies ProviderResourceCleanup;

/** GitLab refused to revoke the token, so a person does it. */
export const GitLabTokenRefused = meta.story({
	args: {
		state: { status: "ready", cleanups: [{ ...gitLabToken, state: "NEEDS_AUTHORIZATION" }] },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Access token")).toBeVisible();
		await expect(
			canvas.getByText(
				/^Hephaestus could not revoke this token.*First check that no workspace uses this token\..*Settings → Access tokens/u,
			),
		).toBeVisible();
	},
});

/** The answer of GitLab was lost, and GitLab still accepts the token. */
export const GitLabTokenUnconfirmed = meta.story({
	args: {
		state: { status: "ready", cleanups: [{ ...gitLabToken, state: "AWAITING_CONFIRMATION" }] },
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				/^GitLab has not confirmed.*First check that no workspace uses this token\..*Settings → Access tokens/u,
			),
		).toBeVisible();
	},
});

/** The words are also true after a lost answer, when Hephaestus only asks and sends no second request. */
export const GitLabTokenChecked = meta.story({
	args: { state: { status: "ready", cleanups: [{ ...gitLabToken, state: "CHECKING" }] } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Hephaestus is asking GitLab whether this token still works."),
		).toBeVisible();
	},
});

export const GitLabTokenWaiting = meta.story({
	args: { state: { status: "ready", cleanups: [{ ...gitLabToken, state: "PENDING" }] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/^This token still works\./u)).toBeVisible();
	},
});

export const SlackBotUser = meta.story({
	args: {
		state: {
			status: "ready",
			cleanups: [
				{
					...cleanup,
					kind: "SLACK",
					resourceType: "BOT_USER",
					parentId: "T123",
					resourceId: "U456",
					release: "INSTANCE_ADMIN_ONLY",
				},
			],
		},
	},
});
export const FreshReplacement = meta.story({
	args: {
		state: {
			status: "ready",
			cleanups: [{ ...cleanup, replacementInUse: true, release: "INSTANCE_ADMIN_ONLY" }],
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("A connection is using a different resource while this removal stays open."),
		).toBeVisible();
	},
});
export const AwaitingLateRemoval = meta.story({
	args: {
		state: {
			status: "ready",
			cleanups: [{ ...cleanup, state: "CONFIRMATION_REQUIRED", release: "AVAILABLE" }],
		},
	},
});
export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	args: {
		state: {
			status: "ready",
			cleanups: [
				{
					...cleanup,
					origin: "https://documentation.engineering.example.test",
					resourceId: "41aa91ab-7e54-4cc0-a344-a60ee874312f",
					release: "AVAILABLE",
				},
			],
		},
		totalPages: 2,
		page: 0,
		onPageChange: fn(),
	},
});

export const InstanceAdministratorOrphan = meta.story({
	args: {
		state: {
			status: "ready",
			cleanups: [
				{
					...cleanup,
					kind: "GITHUB",
					origin: "https://github.com",
					resourceType: "INSTALLATION",
					parentId: "123",
					resourceId: "4242",
					state: "CONFIRMATION_REQUIRED",
					release: "AVAILABLE",
				},
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("App installation")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Confirm removal" })).toBeEnabled();
	},
});

export const InstanceOverviewWithOwner = meta.story({
	args: {
		state: {
			status: "ready",
			cleanups: [
				{
					...cleanup,
					owners: [{ workspaceSlug: "platform", connectionId: 7 }],
					release: "AT_CONNECTION",
				},
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /^Open connection/u })).toHaveAttribute(
			"href",
			expect.stringMatching(/^\/w\/platform\/admin\/integrations\?detail=.*connection(?::|%3A)7/u),
		);
		await expect(
			canvas.getByText(
				"Confirm that removal is complete, then release the block in connection administration.",
			),
		).toBeVisible();
		await expect(canvas.queryByText(/An instance admin can release/u)).not.toBeInTheDocument();
	},
});

export const UnknownTool = meta.story({
	args: {
		state: {
			status: "ready",
			cleanups: [
				{
					...cleanup,
					kind: "OTHER",
					origin: "https://other.example.org",
					owners: [{ workspaceSlug: "platform", connectionId: 7 }],
					release: "AT_CONNECTION",
				},
			],
		},
	},
	play: async ({ canvas }) => {
		// Every connection has the same address, so a tool that this version does not know opens too.
		await expect(
			canvas.getByRole("link", { name: "Open connection for platform, connection 7" }),
		).toBeVisible();
	},
});
