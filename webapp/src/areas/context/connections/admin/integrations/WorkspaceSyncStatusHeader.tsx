import { ChevronDownIcon } from "lucide-react";
import { type ReactElement, type ReactNode, useState } from "react";
import type { SyncConnection } from "@/areas/context/connections/lib/live-connection";
import { connectionScope } from "@/areas/context/connections/lib/settings";
import type { LoadState } from "@/lib/panel-state";

import type {
	ConnectionSyncStatus,
	IntegrationNextAction,
	RateLimitSnapshot,
	SyncJob,
} from "@/api/types.gen";

import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { ButtonGroup } from "@/components/ui/button-group";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { DotSeparator } from "@/components/ui/separator";
import { Skeleton } from "@/components/ui/skeleton";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { asDate } from "@/lib/dates";
import { useNow } from "@/lib/hooks/use-now";
import { formatNumber } from "@/lib/numbers";
import { rendersContent } from "@/lib/react-node";
import { hasText } from "@/lib/text";

import {
	freshnessTone,
	isActiveSyncJob,
	jobTypeLabel,
	neverSyncedLabel,
	nextRunLabel,
	relativeTime,
	returnedJobMessage,
	type SyncTriggerType,
	stateLabel,
} from "./sync-format";
import { WorkspaceActiveJobProgress } from "./WorkspaceActiveJobProgress";
import { WorkspaceConnectionHealthBadge } from "./WorkspaceConnectionHealthBadge";
import { WorkspaceSyncNowButton } from "./WorkspaceSyncNowButton";

/** Under this share of the budget a rate limit is a thing that will break the next sync, not a stat. */
const RATE_LIMIT_WARNING_FRACTION = 0.1;

// Show only vendor measurements, with live backoff taking priority.
// Use numbers for rate limits: a filled budget bar would conflict with the job progress bar.
function rateLimitReading(rateLimit: RateLimitSnapshot, now: number): ReactNode {
	const throttledUntil = asDate(rateLimit.throttledUntil);
	if (throttledUntil && throttledUntil.getTime() > now) {
		return (
			<span className="text-warning">
				Throttled · try again {relativeTime(throttledUntil, now)}
			</span>
		);
	}

	if (rateLimit.limit != null && rateLimit.remaining != null) {
		const isLow =
			rateLimit.limit > 0 && rateLimit.remaining / rateLimit.limit < RATE_LIMIT_WARNING_FRACTION;
		const value = (
			<span className={isLow ? "text-warning tabular-nums" : "tabular-nums"}>
				{formatNumber(rateLimit.remaining)}
				<span> of {formatNumber(rateLimit.limit)} remaining</span>
			</span>
		);
		if (!rateLimit.resetAt) {
			return <>Rate limit · {value}</>;
		}
		return (
			<>
				Rate limit ·{" "}
				<Tooltip>
					<TooltipTrigger className="cursor-help">{value}</TooltipTrigger>
					<TooltipContent>Resets {relativeTime(rateLimit.resetAt, now)}</TooltipContent>
				</Tooltip>
			</>
		);
	}

	if (rateLimit.limit != null) {
		return <span className="tabular-nums">Rate limit {formatNumber(rateLimit.limit)}</span>;
	}

	return null;
}

function ConnectionDiagnostics({ status }: { status: ConnectionSyncStatus }) {
	// Ticks so that a back-off lapsing while the facts are on screen re-renders it out of branch 1.
	const now = useNow();
	const diagnostics: ReactElement[] = [];

	// A fact is only honest when something was observed. `webhookRegistered` is nullable, and null
	// means that this connection tracks no registration: Slack's events arrive through the app's own
	// subscription, and a connection with a personal token registers nothing. Null with no event seen
	// is silence, not a fault. A `false` registration is a measured fact, so it still shows.
	const tracksWebhook = status.webhookRegistered != null || status.lastEventProcessedAt != null;
	if (tracksWebhook) {
		let webhookFact: ReactNode = "No webhook events processed yet";
		if (status.webhookRegistered === false) {
			webhookFact = "Webhook not registered";
		} else if (status.lastEventProcessedAt) {
			webhookFact = (
				<>
					Last webhook event processed <RelativeTime value={status.lastEventProcessedAt} />
				</>
			);
		}
		diagnostics.push(<li key="webhook">{webhookFact}</li>);
	}

	// An observed snapshot can still carry nothing to show (a lapsed throttle with no known ceiling),
	// so the reading decides, not the snapshot.
	const rateLimit = status.rateLimit === undefined ? null : rateLimitReading(status.rateLimit, now);
	if (rendersContent(rateLimit)) {
		diagnostics.push(<li key="rateLimit">{rateLimit}</li>);
	}

	if (status.backfill) {
		diagnostics.push(
			/* The state of the scheduled cycle. "Disabled" means that the background cycle is off, not
			   that the manual Run backfill action is unavailable. */
			<li key="backfill">
				Scheduled backfill: {stateLabel(status.backfill.state)}
				{status.backfill.percent != null && (
					<span className="tabular-nums"> · {status.backfill.percent}%</span>
				)}
			</li>,
		);
	}

	if (diagnostics.length === 0) {
		return null;
	}

	return (
		<ul className="flex flex-wrap items-center gap-x-4 gap-y-1 text-sm text-muted-foreground">
			{diagnostics}
		</ul>
	);
}

/** A failed lookup names the operation the admin can retry. */
type SyncHeaderState =
	| Exclude<LoadState, { status: "error" }>
	| (Extract<LoadState, { status: "error" }> & { failedQuery: "connection" | "status" });

interface SyncRunReceiptProps {
	job?: SyncJob;
	details?: string;
	historyHref: string;
}

function SyncRunReceipt({ job, details, historyHref }: SyncRunReceiptProps) {
	return (
		<div className={job ? "space-y-1 text-sm" : "sr-only"}>
			<p role="status" aria-label="Sync run status" aria-live="polite" aria-atomic="true">
				{job && returnedJobMessage(job)}
			</p>
			{job && (
				<>
					{details != null && <p className="text-muted-foreground">{details}</p>}
					<a className="text-highlight underline underline-offset-4" href={historyHref}>
						Sync history
					</a>
				</>
			)}
		</div>
	);
}

function activeSyncJob(active: SyncJob | undefined, followed: SyncJob | undefined) {
	if (followed && active?.id === followed.id) {
		return isActiveSyncJob(followed) ? followed : undefined;
	}
	return active;
}

function cancelControl(
	job: SyncJob | undefined,
	focusedJobId: number | undefined,
	pending: boolean,
	tracked: boolean,
	readFailed: boolean,
) {
	// Keep the focused control in place until blur, including when a different job takes over.
	if (focusedJobId != null && job?.id !== focusedJobId) {
		return { jobId: undefined, label: "Cancel unavailable", tabIndex: -1, disabled: true };
	}
	if (!job) {
		return;
	}
	let label = "Cancel sync";
	if (job.cancelRequested) {
		label = "Stopping after current step…";
	} else if (pending && tracked) {
		label = "Canceling…";
	}
	return {
		jobId: job.id,
		label,
		tabIndex: 0,
		disabled: readFailed || pending || job.cancelRequested,
	};
}

export interface WorkspaceSyncStatusHeaderProps {
	/** The integration's name, for copy that has to name it ("No GitHub connection found"). */
	label: string;
	entry?: SyncConnection;
	status?: ConnectionSyncStatus;
	state: SyncHeaderState;
	isConnectionActive: boolean;
	/**
	 * What the server offers next. Only `SYNC` shows the triggers. A running job can still be canceled without it.
	 * The notice above the header explains a problem.
	 */
	nextAction?: IntegrationNextAction;
	/** The instance has this integration turned off. Nothing syncs, so the header claims no health. */
	notEnabled?: boolean;
	/** Only the command submitted for this connection should announce progress. */
	pendingCommand?: SyncTriggerType | "CANCEL" | null;
	onSync: () => void;
	onBackfill?: () => void;
	onCancel: () => void;
	/** Integration-specific trailing controls, e.g. GitHub's "Manage installation" link. */
	actions?: ReactElement | undefined;
	syncRun?: SyncRunReceiptProps;
}

/** Shows health against the connection's own cadence. Only the server can offer a new sync. */
export function WorkspaceSyncStatusHeader({
	entry,
	label,
	status,
	state,
	isConnectionActive,
	nextAction,
	notEnabled = false,
	pendingCommand = null,
	onSync,
	onBackfill,
	onCancel,
	actions,
	syncRun,
}: WorkspaceSyncStatusHeaderProps) {
	const [focusedCancelJobId, setFocusedCancelJobId] = useState<number>();
	const followedJob = syncRun?.job;
	const receipt = syncRun && <SyncRunReceipt {...syncRun} />;
	const tracksRuns = syncRun != null;

	const cancelling = pendingCommand === "CANCEL";
	const triggeringType = cancelling ? null : pendingCommand;
	const management = isConnectionActive && !notEnabled ? actions : undefined;
	const readError = state.status === "error" && (
		<QueryErrorAlert
			error={state.error}
			title={
				state.failedQuery === "connection"
					? `Couldn’t load the ${label} connection`
					: `Couldn’t load ${label} sync status`
			}
			pending={state.pending}
			onRetry={state.onRetry}
		/>
	);
	if (state.status === "error" && (!followedJob || !status)) {
		return (
			<ConnectionSection receipt={receipt}>
				{readError}
				{management}
			</ConnectionSection>
		);
	}
	if (state.status === "loading") {
		return (
			<ConnectionSection receipt={receipt}>
				<div className="flex flex-wrap items-center gap-3">
					<Skeleton className="h-5 w-20" />
					<Skeleton className="h-5 w-56" />
					{management ?? <Skeleton className="ms-auto h-8 w-28" />}
				</div>
			</ConnectionSection>
		);
	}
	if (!status) {
		return <MissingStatus entry={entry} label={label} receipt={receipt} management={management} />;
	}
	const activeJob = activeSyncJob(status.activeJob, followedJob);
	const cancel = cancelControl(
		activeJob,
		focusedCancelJobId,
		cancelling,
		tracksRuns,
		state.status === "error",
	);
	const canBackfill = status.backfillSupported && onBackfill != null;
	const offersSync = nextAction === "SYNC" && status.connectionState === "ACTIVE";
	const isTriggerBusy = triggeringType != null || activeJob != null;
	// A stopping job may be retried only as its own type: INITIAL is the server's to run, and a
	// backfill is never replayed as a reconciliation.
	let onRecover: (() => void) | undefined;
	if (activeJob?.cancelRequested === true && !cancelling) {
		if (activeJob.type === "RECONCILIATION") {
			onRecover = onSync;
		} else if (activeJob.type === "BACKFILL" && canBackfill) {
			onRecover = onBackfill;
		}
	}
	const controls = isConnectionActive &&
		!notEnabled &&
		(offersSync || cancel != null || management !== undefined) && (
			<div className="flex flex-wrap items-center gap-2">
				{/* Sync / Backfill / Cancel act on one connection, so they read as one control. */}
				{(offersSync || cancel != null) && (
					<ButtonGroup>
						{offersSync && (
							<WorkspaceSyncNowButton
								onClick={onSync}
								triggeringType={triggeringType}
								activeJob={activeJob}
								disabled={state.status === "error"}
								announce={!tracksRuns}
								onRecover={onRecover}
							/>
						)}
						{canBackfill && offersSync && (
							<DropdownMenu>
								<DropdownMenuTrigger
									render={
										<Button
											variant="outline"
											size="sm"
											disabled={isTriggerBusy || state.status === "error"}
											aria-label="More sync options"
										>
											<ChevronDownIcon className="size-4" />
										</Button>
									}
								/>
								{/* The popup is anchored to a chevron, so it must opt out of the default
								    trigger-width sizing or "Run backfill" lands in a 32px column. */}
								<DropdownMenuContent align="end" className="w-auto min-w-40">
									<DropdownMenuItem onSelect={onBackfill}>Run backfill</DropdownMenuItem>
								</DropdownMenuContent>
							</DropdownMenu>
						)}
						{cancel && (
							<Button
								variant="outline"
								size="sm"
								disabled={cancel.disabled}
								focusableWhenDisabled={tracksRuns}
								tabIndex={cancel.tabIndex}
								onFocus={() => setFocusedCancelJobId(tracksRuns ? cancel.jobId : undefined)}
								onBlur={() => setFocusedCancelJobId(undefined)}
								onClick={onCancel}
							>
								{cancel.label}
							</Button>
						)}
					</ButtonGroup>
				)}
				{management}
			</div>
		);
	return (
		<ConnectionSection receipt={receipt}>
			{readError}
			{/* The facts wrap in their own column, so the controls keep their place beside the first line. */}
			<div className="flex flex-wrap items-start gap-x-4 gap-y-2">
				<div className="flex min-w-0 flex-1 basis-64 flex-wrap items-center gap-x-4 gap-y-2">
					<SyncDetails
						status={status}
						entry={entry}
						enabled={!notEnabled}
						scheduled={offersSync}
						running={activeJob?.status === "RUNNING"}
						announce={!tracksRuns}
					/>
					<ConnectionDiagnostics status={status} />
				</div>
				{controls}
			</div>
			<LastJobFailure status={status} />
			<WorkspaceActiveJobProgress entry={entry} job={activeJob} />
		</ConnectionSection>
	);
}

/** The level's title names the tool and the connection, so this part states only how it runs. */
function ConnectionSection({ children, receipt }: { children: ReactNode; receipt?: ReactNode }) {
	return (
		<section aria-label="Connection" className="space-y-3">
			{children}
			{receipt}
		</section>
	);
}
function SyncDetails({
	status,
	entry,
	enabled,
	scheduled,
	running,
	announce,
}: {
	status: ConnectionSyncStatus;
	entry?: SyncConnection;
	enabled: boolean;
	/** The server offers a sync. Without it no run comes, whatever the schedule still holds. */
	scheduled: boolean;
	running: boolean;
	announce: boolean;
}) {
	const now = useNow();
	const nextRun = scheduled ? nextRunLabel(status.nextScheduledSyncAt, now) : undefined;

	return (
		<div className="flex flex-wrap items-center gap-x-3 gap-y-2">
			{enabled && (
				<WorkspaceConnectionHealthBadge
					health={running ? "SYNCING" : status.health}
					synced={status.lastSuccessfulSyncAt != null}
					announce={announce}
				/>
			)}
			<p className="text-sm">
				{status.lastSuccessfulSyncAt ? (
					<>
						Last synced{" "}
						<RelativeTime
							value={status.lastSuccessfulSyncAt}
							tone={freshnessTone(status.freshness)}
						/>
					</>
				) : (
					/* "Never synced" on a connection with nothing to sync yet is an accusation the
						   facts don't support — a fresh Slack workspace has no activated channels. */
					<span className="text-muted-foreground">
						{status.resourceCounts.total === 0
							? `No ${connectionScope(entry).many} to sync yet`
							: neverSyncedLabel(status.health)}
					</span>
				)}
				{hasText(nextRun) && (
					<span className="text-muted-foreground">
						<DotSeparator inline />
						{nextRun}
					</span>
				)}
			</p>
		</div>
	);
}

function LastJobFailure({ status }: { status: ConnectionSyncStatus }) {
	if (status.lastJob?.status !== "FAILED") {
		return null;
	}
	return (
		<p className="text-sm text-destructive">
			Last {jobTypeLabel(status.lastJob.type).toLowerCase()} failed
			{status.lastJob.finishedAt && (
				<>
					{" "}
					<RelativeTime value={status.lastJob.finishedAt} />
				</>
			)}
			{hasText(status.lastJob.errorSummary) && <> · {status.lastJob.errorSummary}</>}
		</p>
	);
}

function MissingStatus({
	entry,
	label,
	receipt,
	management,
}: Pick<WorkspaceSyncStatusHeaderProps, "entry" | "label"> & {
	receipt?: ReactElement;
	management?: ReactElement;
}) {
	const missing =
		entry?.connectionId === undefined
			? `No ${label} connection found for this workspace.`
			: "Sync status unavailable";
	return (
		<ConnectionSection receipt={receipt}>
			<p className="text-sm text-muted-foreground">
				{entry?.connectionState === "DISCONNECTED" ? `${label} is disconnected.` : missing}
			</p>
			{management}
		</ConnectionSection>
	);
}
