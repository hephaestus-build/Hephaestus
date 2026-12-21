import { formatDistance } from "date-fns";
import {
	ClockIcon,
	RefreshCwIcon,
	CircleCheckIcon,
	TriangleAlertIcon,
	CircleXIcon,
	BanIcon,
} from "lucide-react";
import { definitionFor, type StatusDefs, UNKNOWN_STATUS_DEF } from "@/components/common/status-def";

import type {
	ConnectionSyncStatus,
	IntegrationCatalogEntry,
	SyncJob,
	TriggerSyncJobRequest,
} from "@/api/types.gen";
import type { FreshnessTone } from "@/components/common/RelativeTime";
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
	PENDING: "Pending",
	HEALTHY: "Healthy",
	DEGRADED: "Degraded",
	FAILED: "Failed",
	SUSPENDED: "Suspended",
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

/**
 * The connection lifecycle as a word rather than a wire token — the {@link HEALTH_LABEL} treatment for
 * `connectionState`: a short label for inline use. Copy that must also explain the *consequence* and
 * the *next action* lives in `WorkspaceConnectionStateNotice`, which is the only thing that should be explaining
 * a blocked state at length.
 */
export const CONNECTION_STATE_LABEL: Record<ConnectionState, string> = {
	PENDING: "finishing setup",
	ACTIVE: "connected",
	SUSPENDED: "suspended",
	UNINSTALLED: "removed",
};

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
export const jobStatusLabel = (status: SyncJob["status"]) => jobStatusDef(status).label;
export const jobTypeLabel = (type: SyncJob["type"]) =>
	definitionFor(JOB_TYPE_LABEL, type, stateLabel(type));
export const jobTriggerLabel = (trigger: SyncJob["trigger"]) =>
	definitionFor(JOB_TRIGGER_LABEL, trigger, stateLabel(trigger));

/**
 * The `progress` JSONB narrowed to the shape the server's `SyncProgress` record writes.
 *
 * On the wire this is `{ [key: string]: unknown }` — OpenAPI models the column as a free-form object,
 * so TypeScript gives us no guarantee that any key is present or has the type we expect. Every read
 * goes through this one narrowing rather than casting at each call site: a runner that writes a
 * malformed value degrades to "field absent" instead of rendering `[object Object]` into the admin's
 * status line.
 */
export interface SyncJobProgress {
	phase?: string;
	currentStep?: string;
	currentRepository?: string;
	unitsCompleted?: number;
	unitsTotal?: number;
}

function asNonEmptyString(value: unknown): string | undefined {
	return typeof value === "string" && value.length > 0 ? value : undefined;
}

function asFiniteNumber(value: unknown): number | undefined {
	return typeof value === "number" && Number.isFinite(value) ? value : undefined;
}

export function jobProgress(job: Pick<SyncJob, "progress">): SyncJobProgress {
	const { progress } = job;
	if (progress == null) {
		return {};
	}
	return {
		phase: asNonEmptyString(progress.phase),
		currentStep: asNonEmptyString(progress.currentStep),
		currentRepository: asNonEmptyString(progress.currentRepository),
		unitsCompleted: asFiniteNumber(progress.unitsCompleted),
		unitsTotal: asFiniteNumber(progress.unitsTotal),
	};
}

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

/**
 * A resource is legitimately "one cadence old" for the whole gap between two runs, so 1x would flag
 * the entire fleet right before every scheduled sync. 2x means a run was actually missed — the same
 * multiple `SyncStatusService.rollUp` uses, so a row tinted here is exactly a row counted in
 * `resourceCounts.stale`. 6x is a second band for "long past explaining away".
 */
const STALE_CADENCE_MULTIPLE = 2;
const VERY_STALE_CADENCE_MULTIPLE = 6;

export function freshnessTone(
	lastSyncedAt: Date | string | undefined | null,
	syncIntervalSeconds: number | undefined | null,
	now: number,
): FreshnessTone {
	const date = asDate(lastSyncedAt);
	if (!date) {
		return "never";
	}
	if (syncIntervalSeconds == null || syncIntervalSeconds <= 0) {
		return "unknown";
	}
	const ageSeconds = (now - date.getTime()) / 1000;
	if (ageSeconds > syncIntervalSeconds * VERY_STALE_CADENCE_MULTIPLE) {
		return "veryStale";
	}
	if (ageSeconds > syncIntervalSeconds * STALE_CADENCE_MULTIPLE) {
		return "stale";
	}
	return "fresh";
}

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
