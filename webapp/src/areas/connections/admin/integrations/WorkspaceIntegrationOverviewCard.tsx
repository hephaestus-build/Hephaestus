import { Link } from "@tanstack/react-router";
import { ArrowRightIcon, PaletteIcon, PlugZapIcon } from "lucide-react";
import type { ConnectionSyncStatus, IntegrationCatalogEntry } from "@/api/types.gen";
import { offersGitLabReconnect } from "@/areas/connections/lib/scm-provider";
import { DotSeparator } from "@/components/common/DotSeparator";
import type { LoadState } from "@/components/common/panel-state";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { RelativeTime } from "@/components/common/RelativeTime";
import { definitionFor, isKnownValue, UNKNOWN_STATUS_DEF } from "@/components/common/status-def";
import { useNow } from "@/components/common/use-now";
import { GitHubIcon, GitLabIcon, OutlineIcon, SlackIcon } from "@/components/icons/brand";
import { buttonVariants } from "@/components/ui/button";
import { Card, CardAction, CardContent, CardFooter, CardHeader } from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";

import { freshnessTone, neverSyncedLabel } from "./sync-format";
import { WorkspaceActiveJobProgress } from "./WorkspaceActiveJobProgress";
import { WorkspaceConnectionHealthBadge } from "./WorkspaceConnectionHealthBadge";
import { WorkspaceConnectionStateNotice } from "./WorkspaceConnectionStateNotice";
import { WorkspaceIntegrationCardHeading } from "./WorkspaceIntegrationCardHeading";
import { WorkspaceSyncNowButton } from "./WorkspaceSyncNowButton";

export const DETAIL_ROUTE = {
	GITHUB: "/w/$workspaceSlug/admin/integrations/scm",
	GITLAB: "/w/$workspaceSlug/admin/integrations/scm",
	SLACK: "/w/$workspaceSlug/admin/integrations/slack",
	OUTLINE: "/w/$workspaceSlug/admin/integrations/outline",
	FIGMA: undefined,
} as const satisfies Record<string, string | undefined>;

type DetailRoute = NonNullable<(typeof DETAIL_ROUTE)[keyof typeof DETAIL_ROUTE]>;

export const KIND_ICON = {
	GITHUB: <GitHubIcon className="size-5" />,
	GITLAB: <GitLabIcon className="size-5" />,
	SLACK: <SlackIcon className="size-5" />,
	OUTLINE: <OutlineIcon className="size-5" />,
	FIGMA: <PaletteIcon className="size-5" />,
} satisfies Record<string, React.ReactNode>;

/** An integration kind that this build does not know has no page here and a neutral mark. */
const UnknownKindIcon = UNKNOWN_STATUS_DEF.icon;

/**
 * The two ways a connection can read healthy overall and still be failing its job: errored resources,
 * and the quieter, more common stale ones — a connection whose scheduler has stopped reports HEALTHY
 * forever. Plain tinted text rather than badges: the health badge is the one badge a card gets, and
 * two more would out-shout it.
 */
function ResourceHealthLine({ counts }: { counts: ConnectionSyncStatus["resourceCounts"] }) {
	if (counts.errored === 0 && counts.stale === 0) {
		return null;
	}

	return (
		<p className="flex flex-wrap items-center gap-x-1.5">
			{counts.errored > 0 && <span className="text-destructive">{counts.errored} errored</span>}
			{counts.errored > 0 && counts.stale > 0 && <DotSeparator className="text-muted-foreground" />}
			{counts.stale > 0 && <span className="text-warning">{counts.stale} stale</span>}
			<span className="text-muted-foreground">of {counts.total} resources</span>
		</p>
	);
}

export interface WorkspaceIntegrationOverviewCardProps {
	workspaceSlug: string;
	entry: IntegrationCatalogEntry;
	status?: ConnectionSyncStatus;
	statusState: LoadState;
	pending?: boolean;
	onSync: () => void;
}

export function WorkspaceIntegrationOverviewCard({
	workspaceSlug,
	entry,
	status,
	statusState,
	pending = false,
	onSync,
}: WorkspaceIntegrationOverviewCardProps) {
	const detailTo = isKnownValue(DETAIL_ROUTE, entry.kind) ? DETAIL_ROUTE[entry.kind] : undefined;
	const isConnectionActive = entry.connectionState === "ACTIVE";
	const canSync =
		entry.connected &&
		entry.connectionId != null &&
		!entry.credentialsUnreadableSince &&
		statusState.status === "ready" &&
		status?.connectionState === "ACTIVE" &&
		status.connectionId === entry.connectionId;

	return (
		// `h-full` so a grid of these stretches to one row height and the footer controls line up
		// across the row instead of tracking each card's own content height.
		<Card className="h-full">
			<CardHeader>
				<WorkspaceIntegrationCardHeading className="flex items-center gap-2">
					{definitionFor(KIND_ICON, entry.kind, <UnknownKindIcon className="size-5" />)}
					{entry.displayName}
				</WorkspaceIntegrationCardHeading>
				{/* Health is what sync reports; beside a token the server cannot read it would only mislead. */}
				{entry.connected && status && !entry.credentialsUnreadableSince && (
					<CardAction>
						<WorkspaceConnectionHealthBadge
							health={status.health}
							synced={status.lastSuccessfulSyncAt != null}
							isSyncing={status.activeJob != null}
						/>
					</CardAction>
				)}
			</CardHeader>
			<CardContent className="flex flex-col gap-3">
				<WorkspaceConnectionStateNotice
					connectionState={entry.connected ? entry.connectionState : undefined}
					credentialsUnreadableSince={
						entry.connected ? entry.credentialsUnreadableSince : undefined
					}
					displayName={entry.displayName}
				/>
				<OverviewBody
					workspaceSlug={workspaceSlug}
					entry={entry}
					detailTo={detailTo}
					isConnectionActive={isConnectionActive}
					status={status}
					statusState={statusState}
				/>
			</CardContent>
			{isConnectionActive && (
				<CardFooter
					className={
						entry.credentialsUnreadableSince
							? "mt-auto justify-end gap-2"
							: "mt-auto justify-between gap-2"
					}
				>
					{/* This card's trigger only ever enqueues a reconciliation, so that is what it announces.
					    A sync cannot use a token the server cannot read, so the trigger is not offered then. */}
					{canSync && (
						<WorkspaceSyncNowButton
							onClick={onSync}
							triggeringType={pending ? "RECONCILIATION" : null}
							activeJob={status.activeJob}
							// Only a stopping reconciliation is this trigger's to retry; a backfill or initial
							// sync stays with its detail page.
							onRecover={
								status.activeJob?.cancelRequested === true &&
								status.activeJob.type === "RECONCILIATION"
									? onSync
									: undefined
							}
						/>
					)}
					{detailTo !== undefined && (
						<Link
							to={detailTo}
							params={{ workspaceSlug }}
							className={buttonVariants({ size: "sm", variant: "ghost" })}
						>
							View details<span className="sr-only"> for {entry.displayName}</span>
							<ArrowRightIcon className="size-3.5" />
						</Link>
					)}
				</CardFooter>
			)}
		</Card>
	);
}

interface OverviewBodyProps {
	workspaceSlug: string;
	entry: IntegrationCatalogEntry;
	detailTo: DetailRoute | undefined;
	isConnectionActive: boolean;
	status: ConnectionSyncStatus | undefined;
	statusState: LoadState;
}

/** What a card offers for a kind with no connection: SCM is chosen at creation, and a kind the instance has not enabled has no connect page. */
function DisconnectedAction({
	entry,
	isScm,
	detailTo,
	workspaceSlug,
}: {
	entry: IntegrationCatalogEntry;
	isScm: boolean;
	detailTo: DetailRoute | undefined;
	workspaceSlug: string;
}) {
	if (offersGitLabReconnect(entry)) {
		return (
			<Link
				to={DETAIL_ROUTE.GITLAB}
				params={{ workspaceSlug }}
				className={buttonVariants({ size: "sm" })}
			>
				Reconnect GitLab <ArrowRightIcon className="size-3.5" />
			</Link>
		);
	}
	if (entry.connectionState === "UNINSTALLED" && !entry.connectable) {
		return <p className="text-sm text-muted-foreground">Not enabled on this instance.</p>;
	}
	if (isScm) {
		return (
			<p className="text-sm text-muted-foreground">
				Source control is selected when the workspace is created.
			</p>
		);
	}
	// A kind that this build does not know has no connect page.
	if (!entry.connectable || detailTo === undefined) {
		return <p className="text-sm text-muted-foreground">Not enabled on this instance.</p>;
	}
	return (
		<Link to={detailTo} params={{ workspaceSlug }} className={buttonVariants({ size: "sm" })}>
			Connect <span className="sr-only">{entry.displayName}</span>
			<ArrowRightIcon className="size-3.5" />
		</Link>
	);
}

function OverviewBody({
	workspaceSlug,
	entry,
	detailTo,
	isConnectionActive,
	status,
	statusState,
}: OverviewBodyProps) {
	const now = useNow();
	const isScm = entry.kind === "GITHUB" || entry.kind === "GITLAB";

	if (!entry.connected) {
		return (
			<div className="space-y-3">
				<p className="flex items-center gap-1.5 text-sm text-muted-foreground">
					<PlugZapIcon className="size-4" />
					Not connected
				</p>
				<DisconnectedAction
					entry={entry}
					isScm={isScm}
					detailTo={detailTo}
					workspaceSlug={workspaceSlug}
				/>
			</div>
		);
	}
	if (!isConnectionActive || entry.credentialsUnreadableSince) {
		return null;
	}
	if (statusState.status === "loading") {
		// Two text lines, matching the status strip this resolves into, so the card holds its
		// height across the load.
		return (
			<div className="space-y-2">
				<Skeleton className="h-4 w-56" />
				<Skeleton className="h-4 w-32" />
			</div>
		);
	}
	if (statusState.status === "error") {
		return (
			<QueryErrorAlert
				error={statusState.error}
				title="We could not load sync status"
				pending={statusState.pending}
				onRetry={statusState.onRetry}
			/>
		);
	}
	if (!status) {
		return null;
	}
	return (
		<div className="space-y-2 text-sm">
			<div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-muted-foreground">
				{/* Tinted against this connection's own cadence, so a card is picked out of the
				    triage grid by colour rather than by reading four dates. */}
				<span>
					{status.lastSuccessfulSyncAt ? (
						<>
							Last synced{" "}
							<RelativeTime
								value={status.lastSuccessfulSyncAt}
								tone={freshnessTone(status.lastSuccessfulSyncAt, status.syncIntervalSeconds, now)}
							/>
						</>
					) : (
						neverSyncedLabel(status.health)
					)}
				</span>
				<span>
					{status.lastEventProcessedAt ? (
						<>
							Last event <RelativeTime value={status.lastEventProcessedAt} />
						</>
					) : (
						"No events received yet"
					)}
				</span>
			</div>
			<ResourceHealthLine counts={status.resourceCounts} />
			<WorkspaceActiveJobProgress job={status.activeJob} />
		</div>
	);
}
