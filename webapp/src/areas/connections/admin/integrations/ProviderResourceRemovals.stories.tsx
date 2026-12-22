import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { ProviderResourceRemoval } from "@/api/types.gen";

import { hoursBefore } from "@/stories/story-clock";

import { ProviderResourceRemovals } from "./ProviderResourceRemovals";

const meta = preview.meta({
	component: ProviderResourceRemovals,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		state: { status: "ready", removals: [] },
		onRelease: fn(async () => undefined),
	},
});

const removal = {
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
} satisfies ProviderResourceRemoval;

export const Empty = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No pending provider removals.")).toBeVisible();
	},
});
export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByLabelText("Loading provider removals")).toBeVisible();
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
		await expect(canvas.getByText("We could not load provider removals")).toBeVisible();
	},
});
export const WorkspaceAdministrator = meta.story({
	args: { state: { status: "ready", removals: [{ ...removal, release: "INSTANCE_ADMIN_ONLY" }] } },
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
	args: { state: { status: "ready", removals: [removal] } },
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
			removals: [{ ...removal, state: "REGISTERING", release: "REGISTERING" }],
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
			removals: [{ ...removal, release: "AFTER_COOLDOWN" }],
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
			removals: [{ ...removal, state: "NEEDS_AUTHORIZATION", release: "INSTANCE_ADMIN_ONLY" }],
		},
	},
});
export const SlackBotUser = meta.story({
	args: {
		state: {
			status: "ready",
			removals: [
				{
					...removal,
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
			removals: [{ ...removal, replacementInUse: true, release: "INSTANCE_ADMIN_ONLY" }],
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
			removals: [{ ...removal, state: "CONFIRMATION_REQUIRED", release: "AVAILABLE" }],
		},
	},
});
export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	args: {
		state: {
			status: "ready",
			removals: [
				{
					...removal,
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
			removals: [
				{
					...removal,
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
			removals: [
				{
					...removal,
					owners: [{ workspaceSlug: "platform", connectionId: 7 }],
					release: "AT_CONNECTION",
				},
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: "Open connection administration" }),
		).toHaveAttribute("href", "/w/platform/admin/integrations/outline?removalConnection=7");
		await expect(
			canvas.getByText(
				"Confirm that removal is complete, then release the block in connection administration.",
			),
		).toBeVisible();
		await expect(canvas.queryByText(/An instance admin can release/u)).not.toBeInTheDocument();
	},
});
