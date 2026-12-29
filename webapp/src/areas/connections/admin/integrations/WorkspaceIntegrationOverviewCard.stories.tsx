import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";
import { seminarCourse, studioCourse } from "#screenshot-story";
import { SettingGroup } from "@/components/patterns/forms/SettingGroup";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { withStandardPage } from "@/stories/decorators";
import { withSettingsTab } from "@/stories/workspace-settings";

import type { ConnectionSyncStatus, SyncJob } from "@/api/types.gen";
import { daysBefore, minutesBefore } from "@/stories/story-clock";

import { WorkspaceIntegrationOverviewCard } from "./WorkspaceIntegrationOverviewCard";

const status: ConnectionSyncStatus = {
	connectionId: 7,
	connectionState: "ACTIVE",
	kind: "GITHUB",
	health: "HEALTHY",
	resourceCounts: { total: 12, errored: 0, pending: 0, stale: 0 },
	backfillSupported: true,
	freshness: "FRESH",
	lastSuccessfulSyncAt: minutesBefore(4),
	lastEventProcessedAt: minutesBefore(1),
};

const runningJob: SyncJob = {
	id: 11,
	type: "RECONCILIATION",
	trigger: "MANUAL",
	status: "RUNNING",
	cancelRequested: false,
	createdAt: minutesBefore(2),
	startedAt: minutesBefore(2),
	itemsProcessed: 5,
	itemsTotal: 12,
};

const meta = preview.meta({
	component: WorkspaceIntegrationOverviewCard,
	parameters: { layout: "padded" },
	args: {
		statusState: { status: "ready" },
		workspaceSlug: "demo",
		entry: {
			kind: "GITHUB",
			displayName: "GitHub",
			nextAction: "SYNC",
			managedAtProvider: false,
			credentialsStored: true,
			connectionId: 7,
			connectionState: "ACTIVE",
		},
		status,
		onSync: fn(),
	},
});

/** Enter on the focused button starts the sync. */
export const Connected = meta.story({
	play: async ({ args, canvas, userEvent: user }) => {
		await expect(canvas.getByText("12 repositories")).toBeVisible();
		canvas.getByRole("button", { name: /^1 minute ago/iu }).focus();
		await user.tab();
		await expect(canvas.getByRole("button", { name: "Sync now" })).toHaveFocus();
		await user.keyboard("{Enter}");
		await expect(args.onSync).toHaveBeenCalledOnce();
	},
});

export const RecentActivity = meta.story({
	args: {
		status: {
			...status,
			successfulDays: [14, 21, 17, 6, 9, 16, 12].map((amount, index) => ({
				day: daysBefore(index),
				amount,
			})),
			lastSyncedResource: {
				name: "orbit/flight",
				type: "REPOSITORY",
				id: 12,
				externalId: "orbit/flight",
				state: "SYNCED",
				counts: [],
				freshness: "FRESH",
				lastSyncedAt: minutesBefore(6),
			},
		},
		latestPost: {
			location: "GITHUB",
			feedbackId: "4eb4ab39-d4bf-4c33-9498-97b8b148f240",
			postedAt: minutesBefore(28),
			item: { id: "41", kind: "scm.pull_request", title: "Retry a timed out export", label: "#41" },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "GitHub" })).toHaveAttribute(
			"href",
			"/w/demo/integrations/github",
		);
		await expect(canvas.queryByText("orbit/flight")).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Activity for GitHub" }));
		await expect(canvas.getByText("orbit/flight")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Retry a timed out export" })).toHaveAttribute(
			"href",
			"/w/demo/admin/practices/reviews/feedback?feedbackId=4eb4ab39-d4bf-4c33-9498-97b8b148f240",
		);
	},
});

export const StudioCourse = meta.story({
	args: {
		workspaceSlug: studioCourse.slug,
		entry: {
			kind: "FIGMA",
			displayName: "Figma",
			nextAction: "NONE",
			managedAtProvider: false,
			credentialsStored: false,
		},
		status: undefined,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("FigJam plugin")).toBeVisible();
		await expect(canvas.getByText(/each person pairs the FigJam plugin/iu)).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /sync/iu })).toBeNull();
	},
});

export const ThesisSeminar = meta.story({
	args: {
		workspaceSlug: seminarCourse.slug,
		entry: { ...meta.input.args.entry, kind: "OUTLINE", displayName: "Outline" },
		status: {
			...status,
			kind: "OUTLINE",
			resourceCounts: {
				total: new Set(seminarCourse.work.map(({ item }) => item.container)).size,
				errored: 0,
				pending: 0,
				stale: 0,
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("2 collections")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Outline" })).toHaveAttribute(
			"href",
			`/w/${seminarCourse.slug}/integrations/outline`,
		);
		await expect(canvas.queryByText(/repositories/iu)).toBeNull();
	},
});

export const Syncing = meta.story({
	args: { status: { ...status, health: "FAILED", activeJob: runningJob } },
	play: async ({ canvas }) => {
		await expect(canvas.getByLabelText(/connection health/iu)).toHaveTextContent("Syncing");
	},
});

export const WithErroredResources = meta.story({
	args: {
		status: {
			...status,
			health: "DEGRADED",
			resourceCounts: { total: 12, errored: 3, pending: 0, stale: 0 },
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("3 errored");
		canvas.getByText("12 repositories");
	},
});

export const WithStaleResources = meta.story({
	args: { status: { ...status, resourceCounts: { total: 12, errored: 0, pending: 0, stale: 4 } } },
	play: async ({ canvas }) => {
		canvas.getByText("4 stale");
	},
});

export const WithErroredAndStaleResources = meta.story({
	args: {
		status: {
			...status,
			health: "DEGRADED",
			resourceCounts: { total: 12, errored: 1, pending: 0, stale: 3 },
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("1 errored");
		canvas.getByText("3 stale");
	},
});

export const StaleFreshness = meta.story({
	args: { status: { ...status, lastSuccessfulSyncAt: minutesBefore(200), freshness: "STALE" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /, stale$/iu })).toBeVisible();
	},
});

export const VeryStaleFreshness = meta.story({
	args: { status: { ...status, lastSuccessfulSyncAt: daysBefore(2), freshness: "VERY_STALE" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /, very stale$/iu })).toBeVisible();
	},
});

/** A newer server can name a freshness that this build does not know: the card shows the age and judges nothing. */
export const UnrecognizedFreshness = meta.story({
	args: {
		status: {
			...status,
			lastSuccessfulSyncAt: daysBefore(2),
			// @ts-expect-error A value that a newer server could send.
			freshness: "ANCIENT",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "2 days ago" })).toBeVisible();
	},
});

export const UnknownCadence = meta.story({
	args: {
		status: {
			...status,
			freshness: "UNKNOWN",
			lastSuccessfulSyncAt: minutesBefore(60 * 30),
			lastEventProcessedAt: undefined,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: /stale/iu })).not.toBeInTheDocument();
		canvas.getByText(/ago$/u);
	},
});

/** Connected before any sync has succeeded: the server's `HEALTHY` reads "Not synced yet" until one has. */
export const NeverSynced = meta.story({
	args: {
		status: {
			...status,
			health: "HEALTHY",
			lastSuccessfulSyncAt: undefined,
			freshness: "NEVER",
			lastEventProcessedAt: undefined,
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("status", { name: "Connection health: Not synced yet" }),
		).toBeVisible();
		await expect(canvas.getByText("Waiting for first sync")).toBeVisible();
		await expect(canvas.queryByText(/healthy/iu)).not.toBeInTheDocument();
		await expect(canvas.getByText(/no events received yet/iu)).toBeVisible();
	},
});

const retryStatus = fn();
export const StatusError = meta.story({
	args: {
		status: undefined,
		statusState: {
			status: "error",
			error: { status: 503, detail: "The GitHub API is unavailable." },
			onRetry: retryStatus,
			pending: false,
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText(/couldn’t load sync status/iu);
		canvas.getByText(/github api is unavailable/iu);
		await userEvent.click(canvas.getByRole("button", { name: /retry/iu }));
		await expect(retryStatus).toHaveBeenCalledTimes(1);
	},
});

export const StatusErrorForbidden = meta.story({
	args: {
		status: undefined,
		statusState: {
			status: "error",
			error: { status: 403, detail: "You are not an admin of this workspace." },
			onRetry: fn(),
			pending: false,
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText(/not an admin of this workspace/iu);
		await expect(canvas.queryByRole("button", { name: /sync now/iu })).not.toBeInTheDocument();
		await expect(canvas.queryByRole("button", { name: /retry/iu })).not.toBeInTheDocument();
	},
});

/**
 * ACTIVE, but the stored token cannot be read with the server's key: no sync can start on it, and the
 * card links to the page that takes a new one.
 */
export const CredentialUnreadable = meta.story({
	args: {
		entry: {
			...meta.input.args.entry,
			nextAction: "NONE",
			noActionReason: "PROBLEM",
			problem: { type: "CREDENTIAL_UNREADABLE", action: "REPLACE_TOKEN", since: daysBefore(2) },
		},
		status: { ...status, health: "DEGRADED" },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent: user }) => {
		await expect(canvas.getByText("The stored token can’t be read")).toBeVisible();
		await expect(canvas.getByLabelText(/connection health/iu)).toHaveTextContent("Degraded");
		await expect(canvas.queryByRole("button", { name: /sync now/iu })).not.toBeInTheDocument();
		canvas.getByRole("button", { name: /1 minute ago/iu }).focus();
		await user.tab();
		await expect(canvas.getByRole("link", { name: "Replace token for GitHub" })).toHaveFocus();
	},
});

export const CredentialRefused = meta.story({
	args: {
		entry: {
			...meta.input.args.entry,
			nextAction: "NONE",
			noActionReason: "PROBLEM",
			problem: { type: "CREDENTIAL_REFUSED", action: "REPLACE_TOKEN", since: daysBefore(2) },
		},
		status: { ...status, health: "DEGRADED" },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("GitHub no longer accepts this token")).toBeVisible();
		await expect(canvas.getByLabelText(/connection health/iu)).toHaveTextContent("Degraded");
		await expect(canvas.getByText(/last synced/iu)).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /sync now/iu })).not.toBeInTheDocument();
		await expect(canvas.getByRole("link", { name: "Replace token for GitHub" })).toBeVisible();
	},
});

const gitLabEntry = { ...meta.input.args.entry, kind: "GITLAB", displayName: "GitLab" };

/** The token still works, so a sync can run. */
export const CredentialExpiring = meta.story({
	args: {
		entry: {
			...gitLabEntry,
			problem: { type: "CREDENTIAL_EXPIRING", action: "REPLACE_TOKEN", since: daysBefore(1) },
		},
		status: { ...status, health: "DEGRADED" },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The GitLab token is about to expire")).toBeVisible();
		await expect(canvas.getByRole("button", { name: /sync now/iu })).toBeEnabled();
		await expect(canvas.getByRole("link", { name: "Replace token for GitLab" })).toBeVisible();
	},
});

/** The repair is at GitHub, so the card keeps its plain link to the page. */
export const ProviderSuspended = meta.story({
	args: {
		entry: {
			...meta.input.args.entry,
			managedAtProvider: true,
			credentialsStored: false,
			nextAction: "NONE",
			noActionReason: "PROBLEM",
			problem: { type: "PROVIDER_SUSPENDED", action: "RESTORE_AT_PROVIDER", since: daysBefore(1) },
		},
		status: { ...status, health: "DEGRADED" },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The app is suspended in GitHub")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /sync now/iu })).not.toBeInTheDocument();
		await expect(canvas.getByRole("link", { name: "View details for GitHub" })).toBeVisible();
	},
});

export const WebhookUnavailable = meta.story({
	args: {
		entry: {
			...gitLabEntry,
			problem: { type: "WEBHOOK_UNAVAILABLE", action: "GRANT_WEBHOOK_ACCESS" },
		},
		status: { ...status, health: "DEGRADED" },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("New work shows only after a sync")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "View details for GitLab" })).toBeVisible();
	},
});

export const WebhookConnectionError = meta.story({
	args: {
		entry: {
			...gitLabEntry,
			problem: { type: "WEBHOOK_CONNECTION_ERROR", action: "ASK_OPERATOR" },
		},
		status: { ...status, health: "DEGRADED" },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent: user }) => {
		await user.click(canvas.getByRole("button", { name: /connection details/iu }));
		await expect(canvas.getByText("GitLab reported a failed webhook delivery")).toBeVisible();
		await expect(canvas.getByText(/ask your instance operator/iu)).toBeVisible();
	},
});

export const WebhookHttpError = meta.story({
	args: {
		entry: { ...gitLabEntry, problem: { type: "WEBHOOK_HTTP_ERROR", action: "ASK_OPERATOR" } },
		status: { ...status, health: "DEGRADED" },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent: user }) => {
		await user.click(canvas.getByRole("button", { name: /connection details/iu }));
		await expect(canvas.getByText(/error status/iu)).toBeVisible();
	},
});

export const SlackTokenRefused = meta.story({
	args: {
		entry: {
			...meta.input.args.entry,
			kind: "SLACK",
			displayName: "Slack",
			nextAction: "NONE",
			noActionReason: "PROBLEM",
			problem: { type: "CREDENTIAL_REFUSED", action: "RECONNECT" },
		},
		status: { ...status, kind: "SLACK", health: "DEGRADED" },
		notices: [
			{
				tool: "SLACK",
				cause: "CREDENTIAL_REFUSED",
				action: "RECONNECT",
				openedAt: daysBefore(2),
			},
		],
	},
	play: async ({ canvas, userEvent: user }) => {
		await expect(canvas.getByText("Slack didn’t accept the token")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Reconnect Slack" })).toBeVisible();
		await expect(canvas.queryByText(/IP address/iu)).not.toBeInTheDocument();
		await user.click(canvas.getByRole("button", { name: /connection details/iu }));
		await expect(canvas.getByText(/IP address/iu)).toBeVisible();
		await expect(canvas.getByText(/Opened/u)).toBeVisible();
		await expect(
			canvas.getByText(/connect the same Slack workspace before that date/u),
		).toBeVisible();
	},
});

export const ConnectionDisconnected = meta.story({
	args: {
		entry: {
			kind: "SLACK",
			displayName: "Slack",
			nextAction: "CONNECT",
			managedAtProvider: false,
			credentialsStored: false,
			connectionId: 9,
			connectionState: "DISCONNECTED",
		},
		status: undefined,
	},
	play: async ({ canvas }) => {
		canvas.getByText(/not connected/iu);
		canvas.getByRole("link", { name: /connect slack/iu });
		await expect(canvas.queryByText(/slack is disconnected/iu)).not.toBeInTheDocument();
	},
});

/** Reached with the keyboard, at 320 px in the dark theme. */
export const DisconnectedGitLab = meta.story({
	args: {
		entry: {
			kind: "GITLAB",
			displayName: "GitLab",
			nextAction: "RECONNECT",
			managedAtProvider: false,
			credentialsStored: false,
			connectionId: 9,
			connectionState: "DISCONNECTED",
		},
		status: undefined,
	},
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	play: async ({ canvas, userEvent: user }) => {
		const reconnect = canvas.getByRole("link", { name: "Reconnect GitLab" });
		await user.tab();
		await expect(reconnect).toHaveFocus();
		await expect(reconnect).toHaveAttribute("href", "/w/demo/integrations/gitlab");
		await expect(canvas.queryByRole("button", { name: "Sync now" })).not.toBeInTheDocument();
	},
});

export const GitHubDisconnected = meta.story({
	args: {
		entry: {
			kind: "GITHUB",
			displayName: "GitHub",
			nextAction: "RECONNECT",
			managedAtProvider: true,
			credentialsStored: false,
			connectionId: 9,
			connectionState: "DISCONNECTED",
		},
		status: undefined,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Reconnect GitHub" })).toHaveAttribute(
			"href",
			"/w/demo/integrations/github",
		);
	},
});

export const ScmNotConnected = meta.story({
	args: {
		entry: {
			kind: "GITHUB",
			displayName: "GitHub",
			nextAction: "NONE",
			noActionReason: "CHOSEN_WITH_WORKSPACE",
			managedAtProvider: false,
			credentialsStored: false,
		},
		status: undefined,
	},
	play: async ({ canvas }) => {
		canvas.getByText(/keeps the source control that it was created with/iu);
		await expect(canvas.getByRole("link", { name: "Create another workspace" })).toHaveAttribute(
			"href",
			"/workspaces/new",
		);
		await expect(canvas.queryByRole("link", { name: /connect/iu })).not.toBeInTheDocument();
	},
});

export const Disconnected = meta.story({
	args: {
		entry: {
			kind: "OUTLINE",
			displayName: "Outline",
			nextAction: "CONNECT",
			managedAtProvider: false,
			credentialsStored: false,
		},
		status: undefined,
	},
});

/** This instance has not enabled Outline, so the card links to no connect page. */
export const NotEnabled = meta.story({
	args: {
		entry: {
			kind: "OUTLINE",
			displayName: "Outline",
			nextAction: "NONE",
			noActionReason: "NOT_ENABLED",
			managedAtProvider: false,
			credentialsStored: false,
		},
		status: undefined,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/^not enabled on this instance/iu)).toBeVisible();
		await expect(canvas.queryByRole("link", { name: /connect/iu })).not.toBeInTheDocument();
	},
});

/** The operator turned Slack off while it was connected, so the card says why it offers no sync. */
export const ConnectedButNotEnabled = meta.story({
	args: {
		entry: {
			kind: "SLACK",
			displayName: "Slack",
			nextAction: "NONE",
			noActionReason: "NOT_ENABLED",
			managedAtProvider: false,
			credentialsStored: true,
			connectionId: 7,
			connectionState: "ACTIVE",
		},
		status: { ...status, kind: "SLACK" },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/^not enabled on this instance/iu)).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Sync now" })).not.toBeInTheDocument();
		await expect(canvas.queryByText("Healthy")).not.toBeInTheDocument();
	},
});

/** Slack is turned off, so its page has no Reconnect: the card says who enables it. */
export const TokenRefusedWhileNotEnabled = meta.story({
	args: {
		entry: {
			...meta.input.args.entry,
			kind: "SLACK",
			displayName: "Slack",
			nextAction: "NONE",
			noActionReason: "NOT_ENABLED",
			problem: { type: "CREDENTIAL_REFUSED", action: "RECONNECT", since: daysBefore(2) },
		},
		status: { ...status, kind: "SLACK", health: "DEGRADED" },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent: user }) => {
		await user.click(canvas.getByRole("button", { name: /connection details/iu }));
		await expect(canvas.getByText("Slack didn’t accept the token")).toBeVisible();
		await expect(
			canvas.getByText(/the connection can be repaired after slack is enabled/iu),
		).toBeVisible();
		await expect(canvas.getAllByText(/instance operator/iu)).toHaveLength(1);
		await expect(canvas.queryByRole("link", { name: "Reconnect Slack" })).not.toBeInTheDocument();
		await expect(canvas.getByRole("link", { name: "View details for Slack" })).toBeVisible();
	},
});

/** An ended connection whose data is not erased yet: the card says so and offers no connection until then. */
export const StillErasing = meta.story({
	args: {
		entry: {
			kind: "OUTLINE",
			displayName: "Outline",
			nextAction: "NONE",
			noActionReason: "ERASING",
			managedAtProvider: false,
			credentialsStored: false,
			connectionId: 9,
			connectionState: "DISCONNECTED",
		},
		status: undefined,
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Data deletion is still in progress. Hephaestus retries every few minutes."),
		).toBeVisible();
		await expect(canvas.queryByRole("link")).not.toBeInTheDocument();
	},
});

/** A newer server can name an action or a reason that this build does not know: the card offers nothing. */
export const UnrecognizedNextAction = meta.story({
	args: {
		entry: {
			kind: "OUTLINE",
			displayName: "Outline",
			// @ts-expect-error A value that a newer server could send.
			nextAction: "MIGRATE",
			managedAtProvider: false,
			credentialsStored: false,
		},
		status: undefined,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Not connected")).toBeVisible();
		await expect(canvas.queryByRole("link")).not.toBeInTheDocument();
	},
});

export const UnrecognizedNoActionReason = meta.story({
	args: {
		entry: {
			kind: "OUTLINE",
			displayName: "Outline",
			nextAction: "NONE",
			// @ts-expect-error A value that a newer server could send.
			noActionReason: "UNDER_MAINTENANCE",
			managedAtProvider: false,
			credentialsStored: false,
		},
		status: undefined,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Not connected")).toBeVisible();
		await expect(canvas.queryByRole("link")).not.toBeInTheDocument();
		await expect(canvas.queryByText(/not enabled/iu)).not.toBeInTheDocument();
	},
});

export const NoCollections = meta.story({
	args: {
		...ThesisSeminar.input.args,
		status: {
			...status,
			kind: "OUTLINE",
			resourceCounts: { total: 0, errored: 0, pending: 0, stale: 0 },
			lastSuccessfulSyncAt: undefined,
			lastEventProcessedAt: undefined,
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: "Choose collections for Outline" }),
		).toHaveAttribute("href", `/w/${seminarCourse.slug}/integrations/outline`);
		await expect(canvas.queryByRole("button", { name: "Sync now" })).toBeNull();
	},
});
export const Loading = meta.story({
	args: { status: undefined, statusState: { status: "loading" } },
});

export const StoppingReconciliation = meta.story({
	args: { status: { ...status, activeJob: { ...runningJob, cancelRequested: true } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Check and retry sync" })).toBeEnabled();
	},
});

export const StoppingBackfill = meta.story({
	args: {
		status: { ...status, activeJob: { ...runningJob, type: "BACKFILL", cancelRequested: true } },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Stopping…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getByRole("link", { name: /view details/iu })).toBeVisible();
	},
});

/** An integration kind that this build does not know: a neutral mark, and no page to open here. */
export const UnrecognizedKind = meta.story({
	args: {
		entry: {
			kind: "JIRA",
			displayName: "Jira",
			nextAction: "SYNC",
			managedAtProvider: false,
			credentialsStored: true,
			connectionId: 9,
			connectionState: "ACTIVE",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Jira")).toBeVisible();
		await expect(canvas.queryByRole("link", { name: /View details/u })).toBeNull();
	},
});

export const Integrations = meta.story({
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage, withSettingsTab("integrations", "demo")],
	render: (args) => (
		<PageLayout>
			<PageHeader title="Integrations" />
			<SettingGroup title="Integrations" titleHidden className="border-b">
				<WorkspaceIntegrationOverviewCard {...args} {...SlackTokenRefused.input.args} />
				<WorkspaceIntegrationOverviewCard {...args} {...RecentActivity.input.args} />
				<WorkspaceIntegrationOverviewCard {...args} {...DisconnectedGitLab.input.args} />
				<WorkspaceIntegrationOverviewCard {...args} {...Disconnected.input.args} />
				<WorkspaceIntegrationOverviewCard
					{...args}
					{...StudioCourse.input.args}
					workspaceSlug="demo"
				/>
			</SettingGroup>
		</PageLayout>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Reconnect Slack" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "GitHub" })).toBeVisible();
		await expect(canvas.getByRole("navigation", { name: "Workspace settings" })).toBeVisible();
	},
});
