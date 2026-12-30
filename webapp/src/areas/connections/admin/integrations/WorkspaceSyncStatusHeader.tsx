import { ChevronDownIcon, DatabaseIcon, GaugeIcon, WebhookIcon, ZapOffIcon } from "lucide-react";
import { Fragment, type ReactElement, type ReactNode, useState } from "react";
import type { SyncConnection } from "@/areas/connections/lib/live-connection";
import { connectionScope } from "@/areas/connections/lib/settings";
import { ItemReference } from "@/integrations/items/ItemReference";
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
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { Item, ItemContent, ItemGroup, ItemMedia, ItemTitle } from "@/components/ui/item";
import { Separator, DotSeparator } from "@/components/ui/separator";
import { Skeleton } from "@/components/ui/skeleton";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { useNow } from "@/hooks/use-now";
import { asDate } from "@/lib/dates";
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

/**
 * One diagnostics fact: an icon, a label and a value. Deliberately not a metric tile — these are four
 * scalars an admin scans past on the way to the freshness sentence above, and tile chrome would give
 * them more weight than the reading they exist to qualify.
 */
function DiagnosticItem({
	icon,
	label,
	children,
}: {
	icon: ReactNode;
	label: string;
	children: ReactNode;
}) {
	return (
		<Item size="sm" role="listitem" className="w-auto gap-2 p-0">
			<ItemMedia variant="icon" className="text-muted-foreground">
				{icon}
			</ItemMedia>
			<ItemContent className="gap-0">
				<span className="text-xs text-muted-foreground">{label}</span>
				<ItemTitle className="text-sm font-normal">{children}</ItemTitle>
			</ItemContent>
		</Item>
	);
}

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
				<span className="text-muted-foreground"> / {formatNumber(rateLimit.limit)}</span>
			</span>
		);
		if (!rateLimit.resetAt) {
			return value;
		}
		return (
			<Tooltip>
				<TooltipTrigger className="cursor-help">{value}</TooltipTrigger>
				<TooltipContent>Resets {relativeTime(rateLimit.resetAt, now)}</TooltipContent>
			</Tooltip>
		);
	}

	if (rateLimit.limit != null) {
		return (
			<span className="text-muted-foreground tabular-nums">
				limit {formatNumber(rateLimit.limit)}
			</span>
		);
	}

	return null;
}

function ConnectionDiagnostics({ status }: { status: ConnectionSyncStatus }) {
	// Ticks so that a back-off lapsing while the card is on screen re-renders it out of branch 1.
	const now = useNow();

	// A thin vertical rule separates each fact so the diagnostics scan as one grouped row. The rule is
	// decorative, so it stays out of the assistive-tech list.
	const diagnostics: ReactElement[] = [];

	// Gated like the rate limit below, and for the same reason: a diagnostic is only honest when
	// something was actually observed. `webhookRegistered` is nullable and null means "this connection
	// tracks no registration" — Slack's events arrive through the app's own subscription, a PAT-backed
	// SCM connection registers nothing — so `null` with no event ever seen is not a fault, it is silence.
	// Rendering "Webhook — No events yet" there accuses a connection of a gap it was never watched for.
	// A `false` registration IS a measured fact ("we should have one and don't"), so it still shows.
	const tracksWebhook = status.webhookRegistered != null || status.lastEventProcessedAt != null;
	if (tracksWebhook) {
		let webhookFact: ReactNode = <span className="text-muted-foreground">No events yet</span>;
		if (status.webhookRegistered === false) {
			webhookFact = <span className="text-muted-foreground">Not registered</span>;
		} else if (status.lastEventProcessedAt) {
			webhookFact = <RelativeTime value={status.lastEventProcessedAt} />;
		}
		diagnostics.push(
			<DiagnosticItem
				key="webhook"
				icon={status.webhookRegistered === false ? <ZapOffIcon /> : <WebhookIcon />}
				label="Webhook"
			>
				{webhookFact}
			</DiagnosticItem>,
		);
	}

	// A snapshot exists only when the vendor was observed, but an observed snapshot can still carry
	// nothing renderable (a lapsed throttle with no known ceiling), so the row is gated on the reading
	// itself — not merely on the snapshot's presence — to keep the "Rate limit" label from orphaning.
	const rateLimit = status.rateLimit === undefined ? null : rateLimitReading(status.rateLimit, now);
	if (rendersContent(rateLimit)) {
		diagnostics.push(
			<DiagnosticItem key="rateLimit" icon={<GaugeIcon />} label="Rate limit">
				{rateLimit}
			</DiagnosticItem>,
		);
	}

	if (status.backfill) {
		diagnostics.push(
			/* The scheduled cycle's state — "Disabled" here means the background cycle is off, not that
			   the Run backfill action below (a manual run) is unavailable. */
			<DiagnosticItem key="backfill" icon={<DatabaseIcon />} label="Scheduled backfill">
				{stateLabel(status.backfill.state)}
				{status.backfill.percent != null && (
					<span className="text-muted-foreground tabular-nums"> · {status.backfill.percent}%</span>
				)}
			</DiagnosticItem>,
		);
	}

	// Every row is gated on a real reading, so a connection that reports none (a fresh Slack
	// workspace before its first event) has nothing to qualify — render no empty row rather than an
	// invisible flex box the surrounding `space-y-4` would still pad around.
	if (diagnostics.length === 0) {
		return null;
	}

	return (
		<ItemGroup className="flex-row flex-wrap items-center gap-x-4 gap-y-2">
			{diagnostics.map((diagnostic, index) => (
				<Fragment key={diagnostic.key ?? index}>
					{index > 0 && (
						<Separator
							orientation="vertical"
							aria-hidden
							className="h-8 self-center max-sm:hidden"
						/>
					)}
					{diagnostic}
				</Fragment>
			))}
		</ItemGroup>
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
					? `We could not load the ${label} connection`
					: `We could not load ${label} sync status`
			}
			pending={state.pending}
			onRetry={state.onRetry}
		/>
	);
	if (state.status === "error" && (!followedJob || !status)) {
		return (
			<ConnectionCard receipt={receipt}>
				{readError}
				{management}
			</ConnectionCard>
		);
	}
	if (state.status === "loading") {
		// Mirrors the loaded layout — a headline line, a diagnostics row, a button row — so
		// resolving swaps text into boxes already the right size instead of shifting the page.
		return (
			<ConnectionCard receipt={receipt}>
				<div className="space-y-4">
					<Skeleton className="h-5 w-72" />
					<div className="flex flex-wrap gap-8">
						{Array.from({ length: 3 }, (_, index) => (
							<div key={index} className="space-y-1">
								<Skeleton className="h-3 w-20" />
								<Skeleton className="h-4 w-28" />
							</div>
						))}
					</div>
					{management ?? <Skeleton className="h-8 w-40" />}
				</div>
			</ConnectionCard>
		);
	}
	if (!status) {
		return (
			<MissingStatus
				entry={entry}
				nextAction={nextAction}
				label={label}
				receipt={receipt}
				management={management}
			/>
		);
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
	return (
		<ConnectionCard receipt={receipt}>
			{readError}
			<ItemReference to={status.reference} level="placed" interactive={false} />
			<SyncDetails
				status={status}
				entry={entry}
				enabled={!notEnabled}
				running={activeJob?.status === "RUNNING"}
				announce={!tracksRuns}
			/>
			<WorkspaceActiveJobProgress entry={entry} job={activeJob} />

			{isConnectionActive &&
				!notEnabled &&
				(offersSync || cancel != null || management !== undefined) && (
					<div className="flex flex-wrap items-center gap-2 pt-2">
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
						{management !== undefined && <div className="ml-auto">{management}</div>}
					</div>
				)}
		</ConnectionCard>
	);
}

function ConnectionCard({ children, receipt }: { children: ReactNode; receipt?: ReactNode }) {
	return (
		<Card>
			<CardHeader>
				<CardTitle render={<h2>Connection</h2>} />
			</CardHeader>
			<CardContent className="space-y-4">
				{children}
				{receipt}
			</CardContent>
		</Card>
	);
}
function SyncDetails({
	status,
	entry,
	enabled,
	running,
	announce,
}: {
	status: ConnectionSyncStatus;
	entry?: SyncConnection;
	enabled: boolean;
	running: boolean;
	announce: boolean;
}) {
	const now = useNow();
	const nextRun = nextRunLabel(status.nextScheduledSyncAt, now);

	return (
		<>
			{" "}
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
			<ConnectionDiagnostics status={status} />
			{status.lastJob?.status === "FAILED" && (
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
			)}
		</>
	);
}

function MissingStatus({
	entry,
	nextAction,
	label,
	receipt,
	management,
}: Pick<WorkspaceSyncStatusHeaderProps, "entry" | "nextAction" | "label"> & {
	receipt?: ReactElement;
	management?: ReactElement;
}) {
	const missing =
		entry?.connectionId === undefined
			? `No ${label} connection found for this workspace.`
			: "Sync status unavailable";
	return (
		<ConnectionCard receipt={receipt}>
			{entry && nextAction !== "RECONNECT" && (
				<ItemReference to={entry.reference} level="placed" interactive={false} />
			)}
			<p className="text-sm text-muted-foreground">
				{entry?.connectionState === "DISCONNECTED" ? `${label} is disconnected.` : missing}
			</p>
			{management}
		</ConnectionCard>
	);
}
