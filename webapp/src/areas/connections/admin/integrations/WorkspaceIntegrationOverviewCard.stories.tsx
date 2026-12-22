import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { ApplyAlertUpdate, expectAlertUpdate } from "@/stories/alert-update";

import type { ConnectionSyncStatus, SyncJob } from "@/api/types.gen";
import { daysBefore, minutesBefore } from "@/stories/story-clock";

import { WorkspaceIntegrationOverviewCard } from "./WorkspaceIntegrationOverviewCard";

const SYNC_INTERVAL_SECONDS = 3600;

const status: ConnectionSyncStatus = {
	connectionId: 7,
	connectionState: "ACTIVE",
	kind: "GITHUB",
	health: "HEALTHY",
	resourceCounts: { total: 12, errored: 0, pending: 0, stale: 0 },
	backfillSupported: true,
	syncIntervalSeconds: SYNC_INTERVAL_SECONDS,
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
	tags: ["autodocs"],
	args: {
		statusState: { status: "ready" },
		workspaceSlug: "demo",
		entry: {
			kind: "GITHUB",
			displayName: "GitHub",
			connected: true,
			connectable: true,
			appInstallation: false,
			credentialsStored: true,
			connectionId: 7,
			connectionState: "ACTIVE",
		},
		status,
		onSync: fn(),
	},
});

export const Connected = meta.story();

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
		canvas.getByText(/of 12 resources/iu);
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
	args: { status: { ...status, lastSuccessfulSyncAt: minutesBefore(200) } },
});

export const UnknownCadence = meta.story({
	args: {
		status: {
			...status,
			syncIntervalSeconds: undefined,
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
		canvas.getByText(/could not load sync status/iu);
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
 * ACTIVE, but the stored token cannot be read with the server's key: the overview must say so where
 * it would otherwise show a healthy status strip.
 */
export const CredentialUnreadable = meta.story({
	args: {
		entry: {
			...meta.input.args.entry,
			connectionState: "ACTIVE",
			credentialsUnreadableSince: daysBefore(2),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/the stored token cannot be read/iu)).toBeVisible();
		// The overview does not know the provider's door, so it points at the page that does.
		await expect(canvas.getByText(/the connection’s page says how to replace it/iu)).toBeVisible();
		// Neither a health verdict nor a sync trigger beside a token nothing can use.
		await expect(canvas.queryByText(/healthy/iu)).not.toBeInTheDocument();
		await expect(canvas.queryByRole("button", { name: /sync now/iu })).not.toBeInTheDocument();
	},
});

export const ConnectionSuspended = meta.story({
	args: {
		entry: {
			kind: "GITHUB",
			displayName: "GitHub",
			connected: true,
			connectable: true,
			appInstallation: false,
			credentialsStored: true,
			connectionId: 7,
			connectionState: "SUSPENDED",
		},
		status: { ...status, connectionState: "SUSPENDED", health: "SUSPENDED" },
	},
	render: (args) => (
		<ApplyAlertUpdate>
			{(updated) => (
				<WorkspaceIntegrationOverviewCard
					{...args}
					entry={updated ? args.entry : { ...args.entry, connectionState: "ACTIVE" }}
					status={updated ? args.status : status}
				/>
			)}
		</ApplyAlertUpdate>
	),
	play: async ({ canvas, userEvent: user }) => {
		await expectAlertUpdate(canvas, /syncing is paused/iu, async () =>
			user.click(canvas.getByRole("button", { name: "Apply update" })),
		);
		canvas.getByText(/suspended by the provider/iu);
		await expect(canvas.queryByText(/connection is suspended/iu)).not.toBeInTheDocument();
	},
});

export const ConnectionPending = meta.story({
	args: {
		entry: {
			kind: "SLACK",
			displayName: "Slack",
			connected: true,
			connectable: true,
			appInstallation: false,
			credentialsStored: false,
			connectionId: 9,
			connectionState: "PENDING",
		},
		status: undefined,
	},
	play: async ({ canvas }) => {
		canvas.getByText(/finishing setup/iu);
		await expect(canvas.queryByText(/slack is pending/iu)).not.toBeInTheDocument();
	},
});

export const ConnectionUninstalled = meta.story({
	args: {
		entry: {
			kind: "SLACK",
			displayName: "Slack",
			connected: false,
			connectable: true,
			appInstallation: false,
			credentialsStored: false,
			connectionId: 9,
			connectionState: "UNINSTALLED",
		},
		status: undefined,
	},
	play: async ({ canvas }) => {
		canvas.getByText(/not connected/iu);
		canvas.getByRole("link", { name: /connect slack/iu });
		await expect(canvas.queryByText(/slack is uninstalled/iu)).not.toBeInTheDocument();
	},
});

export const DisconnectedGitLab = meta.story({
	args: {
		entry: {
			kind: "GITLAB",
			displayName: "GitLab",
			connected: false,
			connectable: true,
			appInstallation: false,
			credentialsStored: false,
			connectionId: 9,
			connectionState: "UNINSTALLED",
		},
		status: undefined,
	},
	play: async ({ canvas }) => {
		canvas.getByRole("link", { name: "Reconnect GitLab" });
		await expect(canvas.queryByRole("button", { name: "Sync now" })).not.toBeInTheDocument();
	},
});

export const ScmNotConnected = meta.story({
	args: {
		entry: {
			kind: "GITHUB",
			displayName: "GitHub",
			connected: false,
			connectable: true,
			appInstallation: false,
			credentialsStored: false,
		},
		status: undefined,
	},
	play: async ({ canvas }) => {
		canvas.getByText(/source control is selected when the workspace is created/iu);
		await expect(canvas.queryByRole("link", { name: /connect/iu })).not.toBeInTheDocument();
	},
});

export const Disconnected = meta.story({
	args: {
		entry: {
			kind: "OUTLINE",
			displayName: "Outline",
			connected: false,
			connectable: true,
			appInstallation: false,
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
			connected: false,
			connectable: false,
			appInstallation: false,
			credentialsStored: false,
		},
		status: undefined,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Not enabled on this instance.")).toBeVisible();
		await expect(canvas.queryByRole("link", { name: /connect/iu })).not.toBeInTheDocument();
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
			connectable: true,
			appInstallation: false,
			credentialsStored: true,
			connected: true,
			connectionId: 9,
			connectionState: "ACTIVE",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Jira")).toBeVisible();
		await expect(canvas.queryByRole("link", { name: /View details/u })).toBeNull();
	},
});
