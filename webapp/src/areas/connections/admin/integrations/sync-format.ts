import { formatDistance } from "date-fns";
import {
	ClockIcon,
	RefreshCwIcon,
	CircleCheckIcon,
	TriangleAlertIcon,
	CircleXIcon,
	BanIcon,
} from "lucide-react";
import {
	definitionFor,
	type StatusDefs,
	UNKNOWN_STATUS_DEF,
} from "@/components/patterns/status/status-def";

import type {
	ConnectionSyncStatus,
	IntegrationCatalogEntry,
	SyncFreshness,
	SyncJob,
	TriggerSyncJobRequest,
} from "@/api/types.gen";
import type { FreshnessTone } from "@/components/patterns/content/RelativeTime";
import { asDate } from "@/lib/dates";

/**
 * Poll cadence for sync status/resources/jobs queries. SSE hint invalidation is the primary live
 * channel, so polling is not a co-equal partner — it is either a slow backstop or the degraded
 * substitute for a stream that is down:
 *
 * - **Healthy stream, job running →** 30s backstop. Hint delivery is at-most-once, so a dropped
 *   terminal hint would otherwise strand a "Running" job on screen forever. 30s bounds that
 *   staleness without competing with the sub-second freshness the hints already provide.
 * - **Healthy stream, idle →** no per-query interval. `useSyncEvents` refreshes the section every
 *   60s while visible, including catalogs that a connection change updates. That backstop also
 *   repairs a hint missed while the browser stream stays healthy.
 * - **`livePushUnavailable` →** polling *is* the freshness channel, so pay the full 5s/60s.
 */
export function syncPollInterval(
	hasActiveJob: boolean,
	livePushUnavailable: boolean,
): number | false {
	if (livePushUnavailable) {
		return hasActiveJob ? 5000 : 60_000;
	}
	return hasActiveJob ? 30_000 : false;
}

/**
 * Human "5 minutes ago" phrasing for a timestamp against the caller's `now`. A missing/invalid value
 * renders the {@link fallback} dash — never "now" — so an absent timestamp can't masquerade as a
 * fresh one.
 */
export function relativeTime(
	value: Date | string | undefined | null,
	now: number,
	fallback = "–",
): string {
	const date = asDate(value);
	return date ? formatDistance(date, now, { addSuffix: true }) : fallback;
}

export type ConnectionHealth = ConnectionSyncStatus["health"];

export const HEALTH_LABEL: Record<ConnectionHealth, string> = {
	HEALTHY: "Healthy",
	DEGRADED: "Degraded",
	FAILED: "Failed",
	DISCONNECTED: "Disconnected",
};

/**
 * The server reports an active connection as `HEALTHY` while none of its jobs failed, also before its
 * first sync. "Healthy" would claim a sync that nobody has seen succeed, so until one has, the
 * badge says "Not synced yet". "Connected" is not used here: the Slack page shows it for the bot
 * token's state beside this badge. The server's value stays: it answers "did anything fail".
 */
export function connectionHealthLabel(health: ConnectionHealth, synced: boolean): string {
	return health === "HEALTHY" && !synced ? "Not synced yet" : HEALTH_LABEL[health];
}

/** What a connection with no successful sync yet says in place of its last sync time. */
export function neverSyncedLabel(health: ConnectionHealth): string {
	return health === "HEALTHY" ? "Waiting for first sync" : "Never synced";
}

export type ConnectionState = NonNullable<IntegrationCatalogEntry["connectionState"]>;

export const JOB_STATUS_DEFS = {
	PENDING: {
		label: "Pending",
		icon: ClockIcon,
		badgeVariant: "secondary",
		description: "The sync is waiting to start.",
	},
	RUNNING: {
		label: "Running",
		icon: RefreshCwIcon,
		badgeVariant: "default",
		description: "The sync is in progress.",
	},
	SUCCEEDED: {
		label: "Succeeded",
		icon: CircleCheckIcon,
		badgeVariant: "success",
		description: "The sync finished successfully.",
	},
	SUCCEEDED_WITH_WARNINGS: {
		label: "Succeeded with warnings",
		icon: TriangleAlertIcon,
		badgeVariant: "warning",
		description: "The sync finished with warnings.",
	},
	FAILED: {
		label: "Failed",
		icon: CircleXIcon,
		badgeVariant: "destructive",
		description: "The sync failed.",
	},
	CANCELLED: {
		label: "Canceled",
		icon: BanIcon,
		badgeVariant: "secondary",
		description: "The sync was canceled.",
	},
} satisfies StatusDefs<SyncJob["status"]>;

/**
 * Both `SyncResourceState.state` and `BackfillSummary.state` are free-form, integration-defined
 * strings on the wire, so sentence-case whatever arrives rather than render a raw SCREAMING_SNAKE token:
 * `IN_PROGRESS` → "In progress". There is deliberately no lookup table — each integration owns its own
 * vocabulary, so a table here could only drift out of date and fall back to this same rule anyway.
 */
export function stateLabel(state: string): string {
	const words = state
		.toLowerCase()
		.split(/[\s_]+/u)
		.filter(Boolean)
		.join(" ");
	return words.charAt(0).toUpperCase() + words.slice(1);
}

/**
 * The job types an admin can trigger by hand. `INITIAL` is deliberately excluded: the server runs it
 * once when a connection is first established, and no UI offers it as a button.
 */
export type SyncTriggerType = Extract<TriggerSyncJobRequest["type"], "RECONCILIATION" | "BACKFILL">;

export const JOB_TYPE_LABEL = {
	INITIAL: "Initial sync",
	RECONCILIATION: "Reconciliation",
	BACKFILL: "Backfill",
} satisfies Record<string, string>;

/**
 * A job that already ran and that no server runs now: its server stopped, or the workspace is paused.
 * Another server continues it.
 */
export function waitsToContinue(job: Pick<SyncJob, "status" | "startedAt">) {
	return job.status === "PENDING" && asDate(job.startedAt) != null;
}

export function isActiveSyncJob(job: Pick<SyncJob, "status">) {
	return job.status === "PENDING" || job.status === "RUNNING";
}

/**
 * What the job a trigger returned says, never that this request created it: the server answers an
 * active job of the same type with that job, so a request can come back with a run someone else
 * started, or with the run that is still stopping.
 */
export function returnedJobMessage(
	job: Pick<SyncJob, "type" | "status" | "cancelRequested">,
): string {
	const noun = job.type === "BACKFILL" ? "Backfill" : "Sync";
	if (isActiveSyncJob(job) && job.cancelRequested) {
		return `Still stopping; no new ${noun.toLowerCase()} started`;
	}
	if (job.status === "PENDING") {
		return `${noun} queued`;
	}
	if (job.status === "RUNNING") {
		return `${noun} in progress`;
	}
	return `${noun} ${jobStatusLabel(job.status).toLowerCase()}`;
}

export const JOB_TRIGGER_LABEL = {
	SCHEDULED: "Scheduled",
	MANUAL: "Manual",
	LIFECYCLE: "Lifecycle",
	SYSTEM: "System",
} satisfies Record<string, string>;

/**
 * The words for a job's status, type or trigger. A newer server can name one that this build does
 * not know; the label is then its own token in sentence case, the same rule as `stateLabel`.
 */
export const jobStatusDef = (status: SyncJob["status"]) =>
	definitionFor(JOB_STATUS_DEFS, status, { ...UNKNOWN_STATUS_DEF, label: stateLabel(status) });
/** The status of one job in the history, where a stored `PENDING` has two meanings. */
export const jobDef = (job: Pick<SyncJob, "status" | "startedAt">) =>
	waitsToContinue(job)
		? {
				...JOB_STATUS_DEFS.PENDING,
				label: "Waiting to continue",
				description: "The sync stopped before its end and continues by itself.",
			}
		: jobStatusDef(job.status);
export const jobStatusLabel = (status: SyncJob["status"]) => jobStatusDef(status).label;
export const jobTypeLabel = (type: SyncJob["type"]) =>
	definitionFor(JOB_TYPE_LABEL, type, stateLabel(type));
export const jobTriggerLabel = (trigger: SyncJob["trigger"]) =>
	definitionFor(JOB_TRIGGER_LABEL, trigger, stateLabel(trigger));

/**
 * Display names for the phase tokens `SyncPhase` emits. Unknown tokens are sentence-cased by
 * {@link phaseLabel} rather than dropped — an integration can add a phase without the UI shipping
 * first, and a readable guess beats hiding the chip.
 */
const PHASE_LABEL: Record<string, string> = {
	organization: "Organization",
	repositories: "Repositories",
	issues: "Issues",
	pullRequests: "Pull requests",
	comments: "Comments",
	commits: "Commits",
	teams: "Teams",
	channels: "Channels",
	collections: "Collections",
};

export function phaseLabel(token: string): string {
	return PHASE_LABEL[token] ?? stateLabel(token);
}

const FRESHNESS_TONE = {
	NEVER: "never",
	UNKNOWN: "unknown",
	FRESH: "fresh",
	STALE: "stale",
	VERY_STALE: "veryStale",
} as const satisfies Record<SyncFreshness, FreshnessTone>;

export const freshnessTone = (freshness: SyncFreshness) =>
	definitionFor<FreshnessTone, "unknown">(FRESHNESS_TONE, freshness, "unknown");

/**
 * "next run in about 4 hours" for the connection's `nextScheduledSyncAt`. A freshness reading is
 * uninterpretable without the schedule behind it.
 */
export function nextRunLabel(
	nextScheduledSyncAt: Date | string | undefined | null,
	now: number,
): string | undefined {
	const date = asDate(nextScheduledSyncAt);
	if (!date) {
		return undefined;
	}
	// A schedule that is already due (or overdue — the worker may be busy or down) must not render as
	// "next run 5 minutes ago", which reads as a past event rather than a pending one.
	if (date.getTime() <= now) {
		return "next run due";
	}
	return `next run ${formatDistance(date, now, { addSuffix: true })}`;
}
