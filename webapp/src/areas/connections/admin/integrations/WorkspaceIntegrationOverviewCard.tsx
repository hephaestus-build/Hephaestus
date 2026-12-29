import { Link } from "@tanstack/react-router";
import { ArrowRightIcon, PaletteIcon } from "lucide-react";
import type {
	ConnectionSyncStatus,
	IntegrationCatalogEntry,
	IntegrationNoActionReason,
} from "@/api/types.gen";
import { GitHubIcon, GitLabIcon, OutlineIcon, SlackIcon } from "@/components/icons/brand";
import { ConnectionIcon } from "@/components/icons/concept-icons";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import {
	definitionFor,
	isKnownValue,
	UNKNOWN_STATUS_DEF,
} from "@/components/patterns/status/status-def";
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
import type { LoadState } from "@/lib/panel-state";
import { DETAIL_ROUTE } from "@/lib/provider/integration-routes";

import { repairLinkLabel } from "./connection-problem-copy";
import { freshnessTone, neverSyncedLabel } from "./sync-format";
import { WorkspaceActiveJobProgress } from "./WorkspaceActiveJobProgress";
import { WorkspaceConnectionHealthBadge } from "./WorkspaceConnectionHealthBadge";
import { WorkspaceConnectionStateNotice } from "./WorkspaceConnectionStateNotice";
import { WorkspaceSyncNowButton } from "./WorkspaceSyncNowButton";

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
			{counts.errored > 0 && counts.stale > 0 && <DotSeparator muted />}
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
	const offersSync = entry.nextAction === "SYNC";
	const notEnabled = entry.noActionReason === "NOT_ENABLED";
	// The page has no control for a repair while the integration is off.
	const repairable = notEnabled ? undefined : entry.problem;
	const repairLabel = repairLinkLabel(repairable, entry.kind, entry.displayName);

	return (
		// `h-full` so a grid of these stretches to one row height and the footer controls line up
		// across the row instead of tracking each card's own content height.
		<Card className="h-full">
			<CardHeader>
				<CardTitle
					className="flex items-center gap-2"
					render={
						<h2>
							{definitionFor(KIND_ICON, entry.kind, <UnknownKindIcon className="size-5" />)}
							{entry.displayName}
						</h2>
					}
				/>
				{status && !notEnabled && (
					<CardAction>
						<WorkspaceConnectionHealthBadge
							health={status.activeJob == null ? status.health : "SYNCING"}
							synced={status.lastSuccessfulSyncAt != null}
						/>
					</CardAction>
				)}
			</CardHeader>
			<CardContent className="flex flex-col gap-3">
				<WorkspaceConnectionStateNotice
					problem={entry.problem}
					kind={entry.kind}
					displayName={entry.displayName}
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
					className={offersSync ? "mt-auto justify-between gap-2" : "mt-auto justify-end gap-2"}
				>
					{/* This card's trigger only ever enqueues a reconciliation, so that is what it announces. */}
					{offersSync && status && statusState.status === "ready" && (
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
							className={buttonVariants({
								size: "sm",
								variant: repairLabel === undefined ? "ghost" : "default",
							})}
						>
							{repairLabel ?? "View details"}
							{repairable?.action !== "RECONNECT" && (
								<span className="sr-only"> for {entry.displayName}</span>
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
	const reconnects = entry.nextAction === "RECONNECT";
	// A kind that this build does not know has no page to connect it on.
	if (detailTo === undefined || (entry.nextAction !== "CONNECT" && !reconnects)) {
		return null;
	}
	return (
		<Link to={detailTo} params={{ workspaceSlug }} className={buttonVariants({ size: "sm" })}>
			{reconnects ? (
				`Reconnect ${entry.displayName}`
			) : (
				<>
					Connect <span className="sr-only">{entry.displayName}</span>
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
		return (
			<div className="space-y-3">
				<p className="flex items-center gap-1.5 text-sm text-muted-foreground">
					<ConnectionIcon className="size-4" />
					Not connected
				</p>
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
						"No events received yet"
					)}
				</span>
			</div>
			<ResourceHealthLine counts={status.resourceCounts} />
			<WorkspaceActiveJobProgress job={status.activeJob} />
		</div>
	);
}
