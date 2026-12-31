import { expect, fn, screen, userEvent } from "storybook/test";
import preview from "#.storybook/preview";
import { exampleReference } from "@/stories/integrations/test-data";

import type { ConnectionSyncStatus, SyncJob } from "@/api/types.gen";
import { buttonVariants } from "@/components/ui/button";
import { OutboundMark } from "@/components/ui/inline-link";
import { expectSettledVisible } from "@/stories/overlay";
import { minutesAfter, minutesBefore } from "@/stories/story-clock";

import { WorkspaceSyncStatusHeader } from "./WorkspaceSyncStatusHeader";

const historyHref = "#scm-sync-history";

const baseStatus: ConnectionSyncStatus = {
	connectionId: 7,
	connectionState: "ACTIVE",
	kind: "GITHUB",
	reference: exampleReference({ provider: "GITHUB", kind: "tool", id: "7", title: "GitHub" }),
	health: "HEALTHY",
	resourceCounts: { total: 12, errored: 0, pending: 0, stale: 0 },
	backfillSupported: true,
	freshness: "FRESH",
	lastSuccessfulSyncAt: minutesBefore(4),
	nextScheduledSyncAt: minutesAfter(56),
	lastEventProcessedAt: minutesBefore(1),
	webhookRegistered: true,
	rateLimit: {
		limit: 5000,
		remaining: 4812,
		resetAt: minutesAfter(40),
		observedAt: minutesBefore(2),
	},
};

const runningJob: SyncJob = {
	id: 12,
	type: "RECONCILIATION",
	trigger: "MANUAL",
	status: "RUNNING",
	cancelRequested: false,
	createdAt: minutesBefore(1),
	startedAt: minutesBefore(1),
	itemsProcessed: 5,
	itemsTotal: 12,
};

const meta = preview.meta({
	component: WorkspaceSyncStatusHeader,
	parameters: { layout: "padded" },
	args: {
		entry: {
			kind: "GITHUB",
			connectionId: 7,
			connectionState: "ACTIVE",
			reference: baseStatus.reference,
		},
		state: { status: "ready" },
		label: "GitHub",
		status: baseStatus,
		isConnectionActive: true,
		nextAction: "SYNC",
		onSync: fn(),
		onBackfill: fn(),
		onCancel: fn(),
	},
});

export const Healthy = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByLabelText(/connection health/iu)).toHaveTextContent("Healthy");
	},
});

/** The server offers no sync, for example because it cannot read the stored credential: no trigger shows. */
export const NoSync = meta.story({
	args: { nextAction: "NONE", status: { ...baseStatus, health: "DEGRADED" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByLabelText(/connection health/iu)).toHaveTextContent("Degraded");
		await expect(canvas.queryByRole("button", { name: /sync/iu })).not.toBeInTheDocument();
	},
});

/** The operator turned the integration off while it was connected: the last sync stays, and no health shows. */
export const NotEnabled = meta.story({
	args: {
		entry: {
			kind: "SLACK",
			connectionId: 7,
			reference: exampleReference({
				provider: "SLACK",
				kind: "tool",
				id: "7",
				title: "Slack",
			}),
			scope: { one: "channel", many: "channels" },
		},
		label: "Slack",
		nextAction: "NONE",
		notEnabled: true,
		status: {
			...baseStatus,
			kind: "SLACK",
			reference: exampleReference({
				provider: "SLACK",
				kind: "tool",
				id: "7",
				title: "Slack",
			}),
			backfillSupported: false,
			freshness: "UNKNOWN",
			nextScheduledSyncAt: undefined,
			rateLimit: undefined,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/last synced/iu)).toBeVisible();
		await expect(canvas.queryByLabelText(/connection health/iu)).not.toBeInTheDocument();
		await expect(canvas.queryByRole("button", { name: /sync/iu })).not.toBeInTheDocument();
	},
});

/** A newer server can name an action that this build does not know: no trigger shows. */
export const UnrecognizedNextAction = meta.story({
	args: {
		// @ts-expect-error A value that a newer server could send.
		nextAction: "MIGRATE",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByLabelText(/connection health/iu)).toHaveTextContent("Healthy");
		await expect(canvas.queryByRole("button", { name: /sync/iu })).not.toBeInTheDocument();
	},
});

/** The server offers no sync while a job still runs: no new trigger, but the job can be canceled. */
export const NoSyncWithRunningJob = meta.story({
	args: { nextAction: "NONE", status: { ...baseStatus, activeJob: runningJob } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Cancel sync" })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /sync now/iu })).not.toBeInTheDocument();
		await expect(
			canvas.queryByRole("button", { name: /more sync options/iu }),
		).not.toBeInTheDocument();
	},
});

export const StaleFreshness = meta.story({
	args: {
		status: {
			...baseStatus,
			health: "DEGRADED",
			lastSuccessfulSyncAt: minutesBefore(150),
			freshness: "STALE",
		},
	},
});

export const VeryStaleFreshness = meta.story({
	args: {
		status: {
			...baseStatus,
			health: "DEGRADED",
			lastSuccessfulSyncAt: minutesBefore(60 * 11),
			freshness: "VERY_STALE",
		},
	},
});

export const NextRunDue = meta.story({
	args: { status: { ...baseStatus, nextScheduledSyncAt: minutesBefore(2) } },
	play: async ({ canvas }) => {
		canvas.getByText(/next run due/iu);
	},
});

export const UnknownCadence = meta.story({
	args: {
		status: {
			...baseStatus,
			freshness: "UNKNOWN",
			nextScheduledSyncAt: undefined,
			lastSuccessfulSyncAt: minutesBefore(60 * 20),
			lastEventProcessedAt: undefined,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: /stale/iu })).not.toBeInTheDocument();
		canvas.getByText(/ago$/u);
	},
});

/**
 * Connected, before any sync has succeeded. The server reports `HEALTHY` because nothing has failed
 * (`SyncStatusService.deriveHealth`); the header does not call it healthy until a sync succeeds.
 */
export const NeverSynced = meta.story({
	args: {
		status: { ...baseStatus, health: "HEALTHY", lastSuccessfulSyncAt: undefined },
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("status", { name: "Connection health: Not synced yet" }),
		).toBeVisible();
		await expect(canvas.getByText("Waiting for first sync")).toBeVisible();
		await expect(canvas.queryByText(/healthy/iu)).not.toBeInTheDocument();
		await expect(canvas.queryByText("Never synced")).not.toBeInTheDocument();
	},
});

export const NothingToSyncYet = meta.story({
	args: {
		entry: {
			kind: "SLACK",
			connectionId: 7,
			reference: exampleReference({
				provider: "SLACK",
				kind: "tool",
				id: "7",
				title: "Slack",
			}),
			scope: { one: "channel", many: "channels" },
		},
		label: "Slack",
		status: {
			...baseStatus,
			kind: "SLACK",
			reference: exampleReference({
				provider: "SLACK",
				kind: "tool",
				id: "7",
				title: "Slack",
			}),
			health: "HEALTHY",
			backfillSupported: false,
			lastSuccessfulSyncAt: undefined,
			rateLimit: undefined,
			resourceCounts: { total: 0, errored: 0, pending: 0, stale: 0 },
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText(/no channels to sync yet/iu);
		await expect(canvas.queryByText(/never synced/iu)).not.toBeInTheDocument();
		await expect(
			canvas.getByRole("status", { name: "Connection health: Not synced yet" }),
		).toBeVisible();
		await expect(canvas.queryByText(/healthy/iu)).not.toBeInTheDocument();
	},
});

export const WebhookNotRegistered = meta.story({
	args: { status: { ...baseStatus, webhookRegistered: false } },
	play: async ({ canvas }) => {
		canvas.getByText(/not registered/iu);
	},
});

export const NoWebhookEventsYet = meta.story({
	args: { status: { ...baseStatus, lastEventProcessedAt: undefined } },
	play: async ({ canvas }) => {
		canvas.getByText(/no webhook events processed yet/iu);
	},
});

export const WebhookNotTracked = meta.story({
	args: {
		entry: {
			kind: "GITLAB",
			connectionId: 7,
			reference: exampleReference({
				provider: "GITLAB",
				kind: "tool",
				id: "7",
				title: "GitLab",
			}),
			scope: { one: "project", many: "projects" },
		},
		label: "GitLab",
		status: {
			...baseStatus,
			kind: "GITLAB",
			reference: exampleReference({
				provider: "GITLAB",
				kind: "tool",
				id: "7",
				title: "GitLab",
			}),
			webhookRegistered: undefined,
			lastEventProcessedAt: undefined,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/webhook/iu)).not.toBeInTheDocument();
		await expect(canvas.queryByText(/no webhook events processed yet/iu)).not.toBeInTheDocument();
		await expect(canvas.queryByText(/not registered/iu)).not.toBeInTheDocument();
		canvas.getByText(/rate limit/iu);
	},
});

export const NoDiagnosticsAtAll = meta.story({
	args: {
		entry: {
			kind: "SLACK",
			connectionId: 7,
			reference: exampleReference({
				provider: "SLACK",
				kind: "tool",
				id: "7",
				title: "Slack",
			}),
			scope: { one: "channel", many: "channels" },
		},
		label: "Slack",
		status: {
			...baseStatus,
			kind: "SLACK",
			reference: exampleReference({
				provider: "SLACK",
				kind: "tool",
				id: "7",
				title: "Slack",
			}),
			backfillSupported: false,
			rateLimit: undefined,
			webhookRegistered: undefined,
			lastEventProcessedAt: undefined,
		},
		onBackfill: undefined,
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("listitem")).not.toBeInTheDocument();
	},
});

export const RateLimitNearlyExhausted = meta.story({
	args: {
		status: {
			...baseStatus,
			health: "DEGRADED",
			rateLimit: {
				limit: 5000,
				remaining: 220,
				resetAt: minutesAfter(12),
				observedAt: minutesBefore(1),
			},
		},
	},
});

export const RateLimitResetTooltip = meta.story({
	play: async ({ canvas }) => {
		await userEvent.hover(canvas.getByText("4,812"));
		await expectSettledVisible(await screen.findByText(/resets in/iu));
	},
});

export const RateLimitThrottled = meta.story({
	args: {
		entry: {
			kind: "SLACK",
			connectionId: 7,
			reference: exampleReference({
				provider: "SLACK",
				kind: "tool",
				id: "7",
				title: "Slack",
			}),
			scope: { one: "channel", many: "channels" },
		},
		label: "Slack",
		status: {
			...baseStatus,
			kind: "SLACK",
			reference: exampleReference({
				provider: "SLACK",
				kind: "tool",
				id: "7",
				title: "Slack",
			}),
			health: "DEGRADED",
			backfillSupported: false,
			rateLimit: { observedAt: minutesBefore(1), throttledUntil: minutesAfter(10) },
		},
		onBackfill: undefined,
	},
	play: async ({ canvas }) => {
		const reading = canvas.getByText(/throttled/iu);
		await expect(reading).toHaveTextContent(/try again in/iu);
		await expect(canvas.queryByText(/^\/\s*[\d,]+$/u)).not.toBeInTheDocument();
	},
});

export const RateLimitCeilingOnly = meta.story({
	args: {
		status: {
			...baseStatus,
			rateLimit: { limit: 5000, observedAt: minutesBefore(90) },
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("Rate limit 5,000");
		await expect(canvas.queryByText(/^\/\s*[\d,]+$/u)).not.toBeInTheDocument();
	},
});

export const RateLimitNotReported = meta.story({
	args: {
		status: {
			...baseStatus,
			rateLimit: { observedAt: minutesBefore(90), throttledUntil: minutesBefore(30) },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/rate limit/iu)).not.toBeInTheDocument();
		await expect(canvas.queryByText(/throttled/iu)).not.toBeInTheDocument();
	},
});

export const ScheduledBackfill = meta.story({
	args: { status: { ...baseStatus, backfill: { state: "IN_PROGRESS", percent: 40 } } },
	play: async ({ canvas }) => {
		canvas.getByText("Scheduled backfill: In progress");
		await expect(canvas.queryByText(/IN_PROGRESS/u)).not.toBeInTheDocument();
	},
});

export const BackfillFromSplitMenu = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: /more sync options/iu }));
		await userEvent.click(await screen.findByRole("menuitem", { name: /run backfill/iu }));
		await expect(args.onBackfill).toHaveBeenCalledTimes(1);
	},
});

export const BackfillUnsupported = meta.story({
	args: { status: { ...baseStatus, backfillSupported: false } },
	play: async ({ canvas }) => {
		await expect(
			canvas.queryByRole("button", { name: /more sync options/iu }),
		).not.toBeInTheDocument();
	},
});

export const SyncTriggerPending = meta.story({
	args: { pendingCommand: "RECONCILIATION" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /starting…/iu })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getByRole("button", { name: /more sync options/iu })).toBeDisabled();
	},
});

export const ActiveJobRunning = meta.story({
	args: { status: { ...baseStatus, activeJob: runningJob } },
	play: async ({ args, canvas }) => {
		await expect(canvas.getByLabelText(/connection health/iu)).toHaveTextContent("Syncing");
		const cancel = canvas.getByRole("button", { name: "Cancel sync" });
		await expect(cancel).toBeEnabled();
		await userEvent.click(cancel);
		await expect(args.onCancel).toHaveBeenCalledTimes(1);
	},
});

export const FollowedJob = meta.story({
	args: {
		status: { ...baseStatus, activeJob: runningJob },
		syncRun: { job: runningJob, historyHref },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status", { name: "Sync run status" })).toHaveTextContent(
			"Sync in progress",
		);
		await expect(canvas.getByRole("link", { name: "Sync history" })).toHaveAttribute(
			"href",
			historyHref,
		);
	},
});

export const Cancelling = meta.story({
	args: {
		pendingCommand: "CANCEL",
		status: { ...baseStatus, activeJob: { ...runningJob, cancelRequested: true } },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Stopping…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(
			canvas.queryByRole("button", { name: /check and retry/iu }),
		).not.toBeInTheDocument();
		await expect(
			canvas.getByRole("button", { name: /stopping after current step/iu }),
		).toBeDisabled();
	},
});

export const Slack = meta.story({
	args: {
		entry: {
			kind: "SLACK",
			connectionId: 7,
			reference: exampleReference({
				provider: "SLACK",
				kind: "tool",
				id: "7",
				title: "Slack",
			}),
			scope: { one: "channel", many: "channels" },
		},
		label: "Slack",
		status: {
			...baseStatus,
			kind: "SLACK",
			reference: exampleReference({
				provider: "SLACK",
				kind: "tool",
				id: "7",
				title: "Slack",
			}),
			backfillSupported: false,
			rateLimit: undefined,
			webhookRegistered: undefined,
			resourceCounts: { total: 3, errored: 0, pending: 0, stale: 0 },
		},
		onBackfill: undefined,
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/rate limit/iu)).not.toBeInTheDocument();
		canvas.getByText(/last webhook event processed/iu);
		await expect(canvas.queryByText(/not registered/iu)).not.toBeInTheDocument();
	},
});

export const WithActions = meta.story({
	args: {
		actions: (
			<a
				href="https://github.com/settings/installations"
				target="_blank"
				rel="noreferrer"
				className={buttonVariants({ variant: "outline", size: "sm" })}
			>
				Manage installation on GitHub
				<OutboundMark />
			</a>
		),
	},
	play: async ({ canvas }) => {
		const link = canvas.getByText(/manage installation on github/iu).closest("a");
		await expect(link).toHaveAttribute("href", "https://github.com/settings/installations");
	},
});

export const ConnectionInactive = meta.story({
	args: {
		isConnectionActive: false,
		status: { ...baseStatus, connectionState: "DISCONNECTED", health: "DISCONNECTED" },
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: /sync now/iu })).not.toBeInTheDocument();
	},
});

export const Loading = meta.story({
	args: { status: undefined, state: { status: "loading" }, syncRun: { historyHref } },
});

export const Missing = meta.story({
	args: {
		entry: undefined,
		status: undefined,
		isConnectionActive: false,
		syncRun: { historyHref },
	},
});

export const LoadError = meta.story({
	args: {
		status: undefined,
		state: {
			status: "error",
			pending: false,
			onRetry: fn(),
			failedQuery: "connection",
			error: new Error("503 Service Unavailable"),
		},
	},
	play: async ({ args, canvas }) => {
		canvas.getByText(/couldn’t load the github connection/iu);
		await userEvent.click(canvas.getByRole("button", { name: /retry/iu }));
		await expect(args.state.status === "error" && args.state.onRetry).toHaveBeenCalledTimes(1);
	},
});

export const StatusLoadError = meta.story({
	args: {
		status: undefined,
		state: {
			status: "error",
			pending: false,
			onRetry: fn(),
			failedQuery: "status",
			error: new Error("503 Service Unavailable"),
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText(/couldn’t load github sync status/iu);
	},
});

export const FollowedRunStatusLoadError = meta.story({
	args: {
		status: { ...baseStatus, activeJob: runningJob },
		state: {
			status: "error",
			pending: false,
			onRetry: fn(),
			failedQuery: "status",
			error: new Error("503 Service Unavailable"),
		},
		syncRun: {
			job: runningJob,
			details: "Details could not load. Status unconfirmed.",
			historyHref,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status", { name: "Sync run status" })).toHaveTextContent(
			"Sync in progress",
		);
		canvas.getByText("Details could not load. Status unconfirmed.");
	},
});

export const StoppingBackfill = meta.story({
	args: {
		status: {
			...baseStatus,
			activeJob: { ...runningJob, type: "BACKFILL", cancelRequested: true },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Check and retry backfill" })).toBeEnabled();
		await expect(canvas.getByRole("button", { name: "More sync options" })).toBeDisabled();
	},
});

export const StoppingInitial = meta.story({
	args: {
		status: { ...baseStatus, activeJob: { ...runningJob, type: "INITIAL", cancelRequested: true } },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Stopping…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(
			canvas.queryByRole("button", { name: /check and retry/iu }),
		).not.toBeInTheDocument();
	},
});

export const StoppingUnsupportedBackfill = meta.story({
	args: {
		status: {
			...baseStatus,
			backfillSupported: false,
			activeJob: { ...runningJob, type: "BACKFILL", cancelRequested: true },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Stopping…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(
			canvas.queryByRole("button", { name: /check and retry/iu }),
		).not.toBeInTheDocument();
	},
});

export const FailureAfterSuccessfulSync = meta.story({
	args: {
		status: {
			...baseStatus,
			health: "FAILED",
			lastJob: {
				...runningJob,
				status: "FAILED",
				finishedAt: minutesBefore(1),
				errorSummary: "Access expired.",
			},
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText(/Last synced/u);
		canvas.getByText(/Last reconciliation failed/u);
		canvas.getByText(/Access expired/u);
	},
});

export const AdministrationDuringStatusFailure = meta.story({
	args: {
		status: undefined,
		state: {
			status: "error",
			failedQuery: "status",
			error: new Error("Unavailable"),
			onRetry: fn(),
			pending: false,
		},
		actions: (
			<a href="https://code.example.org:8443/settings/installations/12">
				Manage installation on GitHub
			</a>
		),
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: "Manage installation on GitHub" }),
		).toHaveAttribute("href", "https://code.example.org:8443/settings/installations/12");
		await expect(canvas.queryByRole("button", { name: "Sync now" })).toBeNull();
	},
});
