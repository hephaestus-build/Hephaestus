import { Link } from "@tanstack/react-router";
import { ArrowRightIcon } from "lucide-react";
import type {
	ConnectionSyncStatus,
	IntegrationCatalogEntry,
	IntegrationNoActionReason,
} from "@/api/types.gen";
import { syncStatusOf } from "@/areas/connections/lib/live-connection";
import { connectionScope } from "@/areas/connections/lib/settings";
import { ConnectionIcon } from "@/components/icons/concept-icons";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor, isKnownValue } from "@/components/patterns/status/status-def";
import { buttonVariants } from "@/components/ui/button";
import {
	Card,
	CardAction,
	CardContent,
	CardFooter,
	CardHeader,
	CardTitle,
} from "@/components/ui/card";
import { InlineLink } from "@/components/ui/inline-link";
import { DotSeparator } from "@/components/ui/separator";
import { Skeleton } from "@/components/ui/skeleton";
import { ItemReference } from "@/integrations/items/ItemReference";
import { count, refText } from "@/integrations/items/sentence";
import { isAvailableReference, isVisibleReference } from "@/lib/item-reference";
import { formatNumber } from "@/lib/numbers";
import type { LoadState } from "@/lib/panel-state";
import { DETAIL_ROUTE } from "@/lib/provider/integration-routes";

import { repairLinkLabel } from "./connection-problem-copy";
import { freshnessTone, neverSyncedLabel } from "./sync-format";
import { WorkspaceActiveJobProgress } from "./WorkspaceActiveJobProgress";
import { WorkspaceConnectionHealthBadge } from "./WorkspaceConnectionHealthBadge";
import { WorkspaceConnectionStateNotice } from "./WorkspaceConnectionStateNotice";
import { WorkspaceSyncNowButton } from "./WorkspaceSyncNowButton";

type DetailRoute = NonNullable<(typeof DETAIL_ROUTE)[keyof typeof DETAIL_ROUTE]>;

/** A healthy connection can still have stale or errored resources. */
function ResourceHealthLine({
	counts,
	entry,
}: {
	counts: ConnectionSyncStatus["resourceCounts"];
	entry: IntegrationCatalogEntry;
}) {
	const total = count(counts.total, connectionScope(entry));
	const hasDetails = counts.errored > 0 || counts.stale > 0 || counts.pending > 0;

	return (
		<p className="flex flex-wrap items-center gap-x-1.5">
			{counts.errored > 0 && (
				<span className="text-destructive">{formatNumber(counts.errored)} errored</span>
			)}
			{counts.errored > 0 && counts.stale > 0 && <DotSeparator muted />}
			{counts.stale > 0 && <span className="text-warning">{formatNumber(counts.stale)} stale</span>}
			{counts.pending > 0 && <span>{formatNumber(counts.pending)} pending</span>}
			<span className="text-muted-foreground">
				{hasDetails && "of "}
				{total}
			</span>
		</p>
	);
}

function connectionLabel(entry: IntegrationCatalogEntry) {
	return isVisibleReference(entry.reference) &&
		(entry.reference.origin.host !== undefined || isAvailableReference(entry.reference.place))
		? refText(entry.reference, "placed")
		: entry.displayName;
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
	status: reading,
	statusState,
	pending = false,
	onSync,
}: WorkspaceIntegrationOverviewCardProps) {
	const detailTo = isKnownValue(DETAIL_ROUTE, entry.kind) ? DETAIL_ROUTE[entry.kind] : undefined;
	const isConnectionActive = entry.connectionState === "ACTIVE" && entry.connectionId !== undefined;
	const status = isConnectionActive ? syncStatusOf(entry, reading) : undefined;
	const offersSync =
		entry.noActionReason === undefined &&
		entry.nextAction === "SYNC" &&
		status?.connectionState === "ACTIVE";
	const notEnabled = entry.noActionReason === "NOT_ENABLED";
	// The page has no control for a repair while the integration is off.
	const repairable = notEnabled ? undefined : entry.problem;
	const repairLabel = repairLinkLabel(repairable, entry.kind, entry.displayName);
	const source = connectionLabel(entry);

	return (
		// `h-full` so a grid of these stretches to one row height and the footer controls line up
		// across the row instead of tracking each card's own content height.
		<Card className="h-full">
			<CardHeader>
				<CardTitle
					className="min-w-0 wrap-anywhere"
					render={
						<h2>
							<ItemReference to={entry.reference} level="placed" interactive={false} />
						</h2>
					}
				/>
				{status && !notEnabled && (
					<CardAction>
						<WorkspaceConnectionHealthBadge
							health={status.activeJob?.status === "RUNNING" ? "SYNCING" : status.health}
							synced={status.lastSuccessfulSyncAt != null}
						/>
					</CardAction>
				)}
			</CardHeader>
			<CardContent className="flex flex-col gap-3">
				<WorkspaceConnectionStateNotice
					problem={entry.problem}
					entry={entry}
					notEnabled={notEnabled}
				/>
				<OverviewBody
					workspaceSlug={workspaceSlug}
					entry={entry}
					detailTo={detailTo}
					isConnectionActive={isConnectionActive}
					status={status}
					statusState={statusState}
				/>
				{isConnectionActive && notEnabled && (
					<p className="text-sm text-muted-foreground">{NO_ACTION_COPY.NOT_ENABLED}</p>
				)}
			</CardContent>
			{isConnectionActive && (
				<CardFooter
					className={
						offersSync
							? "mt-auto flex-wrap justify-between gap-2"
							: "mt-auto flex-wrap justify-end gap-2"
					}
				>
					{/* This card's trigger only ever enqueues a reconciliation, so that is what it announces. */}
					{offersSync && statusState.status === "ready" && (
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
							search={{ connectionId: entry.connectionId }}
							className={buttonVariants({
								size: "sm",
								variant: repairLabel === undefined ? "ghost" : "default",
							})}
						>
							{repairLabel ?? "View details"}
							{repairable?.action === "RECONNECT" ? (
								source !== entry.displayName && <span className="sr-only"> · {source}</span>
							) : (
								<span className="sr-only"> for {source}</span>
							)}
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

/** A problem needs no words here: the notice above explains it. */
const NO_ACTION_COPY = {
	ERASING: "Hephaestus is still erasing the data. It tries again every few minutes.",
	NOT_ENABLED: "Not enabled on this instance. Ask your instance operator to enable it.",
	CHOSEN_WITH_WORKSPACE: "A workspace keeps the source control that it was created with.",
	PROBLEM: undefined,
} satisfies Record<IntegrationNoActionReason, string | undefined>;

function NextStep({
	entry,
	detailTo,
	workspaceSlug,
}: Pick<OverviewBodyProps, "entry" | "detailTo" | "workspaceSlug">) {
	if (entry.noActionReason !== undefined) {
		const copy = definitionFor(NO_ACTION_COPY, entry.noActionReason, undefined);
		return (
			copy !== undefined && (
				<p className="text-sm text-muted-foreground">
					{copy}
					{entry.noActionReason === "CHOSEN_WITH_WORKSPACE" && (
						<>
							{" "}
							<InlineLink render={<Link to="/workspaces/new" />}>
								Create another workspace
							</InlineLink>{" "}
							to use {entry.displayName}.
						</>
					)}
				</p>
			)
		);
	}
	const source = connectionLabel(entry);
	const reconnects = entry.nextAction === "RECONNECT";
	// A kind that this build does not know has no page to connect it on.
	if (detailTo === undefined || (entry.nextAction !== "CONNECT" && !reconnects)) {
		return null;
	}
	return (
		<Link
			to={detailTo}
			params={{ workspaceSlug }}
			search={{ connectionId: entry.connectionId }}
			className={buttonVariants({ size: "sm" })}
		>
			{reconnects ? (
				<>
					Reconnect {entry.displayName}
					{source !== entry.displayName && <span className="sr-only"> · {source}</span>}
				</>
			) : (
				<>
					Connect <span className="sr-only">{source}</span>
				</>
			)}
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
	if (!isConnectionActive) {
		const unknown =
			entry.connectionId === undefined && entry.connectionState === undefined
				? "Not connected"
				: "Status unknown";
		return (
			<div className="space-y-3">
				<p className="flex items-center gap-1.5 text-sm text-muted-foreground">
					<ConnectionIcon className="size-4" />
					{entry.connectionState === "DISCONNECTED" ? "Disconnected" : unknown}
				</p>
				{entry.eraseAfter && (
					<p className="text-sm text-muted-foreground">
						Data scheduled for erasure <RelativeTime value={entry.eraseAfter} upcoming />.
					</p>
				)}
				<NextStep entry={entry} detailTo={detailTo} workspaceSlug={workspaceSlug} />
			</div>
		);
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
		return <p className="text-sm text-muted-foreground">Sync status unavailable</p>;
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
								tone={freshnessTone(status.freshness)}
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
						"No events processed yet"
					)}
				</span>
			</div>
			<ResourceHealthLine entry={entry} counts={status.resourceCounts} />
			<WorkspaceActiveJobProgress entry={entry} job={status.activeJob} />
		</div>
	);
}
