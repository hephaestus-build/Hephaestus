import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Button } from "@/components/ui/button";
import { withStandardPage } from "@/stories/decorators";
import { daysAfter, daysBefore } from "@/stories/story-clock";

import { WorkspaceMcpClientGrantsSection } from "./WorkspaceMcpClientGrantsSection";

import {
	WorkspaceSettingsHeader,
	WorkspaceSettingsPage,
	type WorkspaceSettingsPageProps,
} from "./WorkspaceSettingsPage";

const publicActivity = {
	workspaceName: "AET",
	providerType: "GITHUB",
	address: "https://hephaestus.build/w/ase",
	state: {
		status: "ready",
		enabled: false,
		allowSearchEngines: false,
		contributorsWithoutAccount: false,
		live: false,
		pending: undefined,
	},
	onEnabledChange: fn(),
	onSearchEnginesChange: fn(),
	onContributorsWithoutAccountChange: fn(),
} satisfies WorkspaceSettingsPageProps["publicActivity"];

const hiddenPeople = {
	state: {
		status: "ready",
		people: [{ id: 11, login: "ada", name: "Ada Lovelace", avatarUrl: "" }],
	},
	restoring: undefined,
	onShowAgain: fn(),
} satisfies WorkspaceSettingsPageProps["hiddenPeople"];

const meta = preview.meta({
	component: WorkspaceSettingsPage,
	parameters: {
		layout: "fullscreen",
		chromatic: { viewports: [320, 1440] },
	},
	decorators: [withStandardPage],
	render: (args) => (
		<PageLayout>
			<WorkspaceSettingsHeader />
			<WorkspaceSettingsPage {...args} />
		</PageLayout>
	),
	tags: ["page"],
	args: {
		workspaceSlug: "ase",
		practicesEnabled: true,
		boardReviews: { status: "ready", enabled: false, pending: false, onChange: fn() },
		publicActivity,
		hiddenPeople,
		dangerZone: {
			ownerCheck: { status: "known", owner: true },
			deleting: false,
			onDelete: fn(async () => undefined),
			confirmation: {
				open: false,
				onOpenChange: fn(),
				state: { status: "ready" as const, providers: [] },
				onSignIn: fn(),
			},
		},
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		// Activity and Hephaestus have no switch here: this card only says where each is decided.
		const capabilities = within(canvas.getByRole("region", { name: "Capabilities" }));
		await expect(capabilities.queryByRole("switch")).not.toBeInTheDocument();
		await expect(canvas.getByRole("switch", { name: "Publish the page" })).not.toBeChecked();
		await expect(canvas.getByRole("link", { name: /AI models/u })).toHaveAttribute(
			"href",
			"/w/ase/admin/models",
		);
		await canvas.findByRole("button", { name: /^delete workspace$/iu });
	},
});

const showSetup = fn();

export const RestoreGetStarted = meta.story({
	args: {
		showSetup: (
			<Button onClick={showSetup} size="sm" variant="outline">
				Show Get started again
			</Button>
		),
	},
	play: async ({ canvas, userEvent }) => {
		const section = canvas.getByRole("region", { name: "Get started" });
		await expect(
			within(section).getByRole("heading", { name: "Get started", level: 2 }),
		).toBeVisible();
		await userEvent.click(within(section).getByRole("button", { name: "Show Get started again" }));
		await expect(showSetup).toHaveBeenCalledOnce();
	},
});

/**
 * The hide dialog sends an admin to Hidden people here, and the Activity capability links to it, so
 * the way back from hiding someone has one place and one name on this page.
 */
export const HiddenPeople = meta.story({
	play: async ({ canvas }) => {
		const capabilities = within(canvas.getByRole("region", { name: "Capabilities" }));
		await expect(capabilities.getByRole("link", { name: "Hidden people" })).toHaveAttribute(
			"href",
			"/w/ase/admin/settings#hidden-people",
		);
		const section = canvas.getByRole("region", { name: "Hidden people" });
		const target = section.closest("#hidden-people");
		await expect(target).toHaveAttribute("tabindex", "-1");
		const hidden = within(section);
		await expect(hidden.getByText("Ada Lovelace")).toBeVisible();
		await expect(hidden.getByRole("button", { name: "Show again" })).toBeEnabled();
	},
});

export const PracticeReviewsOff = meta.story({
	args: { practicesEnabled: false },
	play: async ({ canvas }) => {
		const capabilities = within(canvas.getByRole("region", { name: "Capabilities" }));
		await expect(capabilities.getByText("Off")).toBeVisible();
	},
});

const enableBoardReviews = fn();

export const BoardReviewsOff = meta.story({
	args: {
		boardReviews: { status: "ready", enabled: false, pending: false, onChange: enableBoardReviews },
	},
	play: async ({ canvas, userEvent }) => {
		const control = canvas.getByRole("switch", { name: "Enable board reviews" });
		await expect(control).not.toBeChecked();
		await userEvent.click(control);
		await expect(enableBoardReviews).toHaveBeenCalledWith(true);
	},
});

const disableBoardReviews = fn();

export const BoardReviewsOn = meta.story({
	args: {
		boardReviews: { status: "ready", enabled: true, pending: false, onChange: disableBoardReviews },
	},
	play: async ({ canvas, userEvent }) => {
		const control = canvas.getByRole("switch", { name: "Enable board reviews" });
		await expect(control).toBeChecked();
		await userEvent.click(control);
		await expect(disableBoardReviews).toHaveBeenCalledWith(false);
	},
});

export const BoardReviewsSaving = meta.story({
	args: { boardReviews: { status: "ready", enabled: true, pending: true, onChange: fn() } },
	play: async ({ canvas }) => {
		const control = canvas.getByRole("switch", { name: "Enable board reviews" });
		await expect(control).toBeChecked();
		await expect(control).toHaveAttribute("aria-busy", "true");
	},
});

export const BoardReviewsLoading = meta.story({
	args: { boardReviews: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Board reviews" })).toBeVisible();
		await expect(
			canvas.queryByRole("switch", { name: "Enable board reviews" }),
		).not.toBeInTheDocument();
	},
});

const retryBoardReviews = fn();

export const BoardReviewsUnavailable = meta.story({
	args: {
		boardReviews: {
			status: "error",
			error: { status: 503, title: "Service unavailable" },
			pending: false,
			onRetry: retryBoardReviews,
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("button", { name: "Retry (board reviews)" })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry (board reviews)" }));
		await expect(retryBoardReviews).toHaveBeenCalledOnce();
	},
});

/** An instance with MCP clients on shows the clients that an admin connected, before the danger zone. */
export const WithConnectedMcpClients = meta.story({
	args: {
		mcpClients: (
			<WorkspaceMcpClientGrantsSection
				state={{ status: "ready" }}
				grants={[
					{
						id: "8a1f6c3e-2b47-4d55-9f0e-1c2d3e4f5a6b",
						clientHost: "claude.ai",
						clientName: "Claude Code",
						approvedBy: "Ada Lovelace",
						scopes: ["practices:read"],
						approvedAt: daysBefore(3),
						passkeyBacked: false,
						lastUsedAt: daysBefore(1),
						expiresAt: daysAfter(4),
					},
				]}
				onRevoke={fn()}
			/>
		),
	},
	play: async ({ canvas }) => {
		const clients = within(canvas.getByRole("region", { name: "Connected MCP clients" }));
		await expect(clients.getByRole("button", { name: "Disconnect claude.ai" })).toBeEnabled();
	},
});
