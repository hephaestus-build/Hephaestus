import { Link } from "@tanstack/react-router";
import { ArrowRightIcon, PlugZapIcon, TriangleAlertIcon } from "lucide-react";
import type {
	ConnectionProblem,
	ConnectionSyncStatus,
	IntegrationCatalogEntry,
	IntegrationNoActionReason,
	WorkspaceNotice,
} from "@/api/types.gen";
import { getProviderIcon } from "@/components/icons/integration-provider-icons";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor, isKnownValue } from "@/components/patterns/status/status-def";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { buttonVariants } from "@/components/ui/button";
import {
	Card,
	CardAction,
	CardContent,
	CardFooter,
	CardHeader,
	CardTitle,
} from "@/components/ui/card";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { asDate } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import type { LoadState } from "@/lib/panel-state";
import { integrationDetail, integrationPageTitle } from "@/lib/provider/integration-details";
import { DETAIL_ROUTE } from "@/lib/provider/integration-routes";

import { connectionProblemCopy, repairLinkLabel } from "./connection-problem-copy";
import { freshnessTone, neverSyncedLabel } from "./sync-format";
import { WorkspaceActiveJobProgress } from "./WorkspaceActiveJobProgress";
import { WorkspaceConnectionHealthBadge } from "./WorkspaceConnectionHealthBadge";
import { WorkspaceFailedEventsNotice } from "./WorkspaceFailedEventsNotice";
import { WorkspaceSyncNowButton } from "./WorkspaceSyncNowButton";

const NO_NOTICES: readonly WorkspaceNotice[] = [];

type DetailRoute = NonNullable<(typeof DETAIL_ROUTE)[keyof typeof DETAIL_ROUTE]>;

function ResourceHealthLine({ status }: { status: ConnectionSyncStatus }) {
	const { total, pending, errored, stale } = status.resourceCounts;
	const { one, many } = integrationDetail(status.kind).resource;
	return (
		<p className="flex flex-wrap items-center gap-x-3 gap-y-1 tabular-nums">
			<span className="font-medium">
				{formatNumber(total)} {total === 1 ? one : many}
			</span>
			{pending > 0 && (
				<span className="text-muted-foreground">{formatNumber(pending)} pending</span>
			)}
			{errored > 0 && <span className="text-destructive">{formatNumber(errored)} errored</span>}
			{stale > 0 && <span className="text-warning">{formatNumber(stale)} stale</span>}
		</p>
	);
}

export interface WorkspaceIntegrationOverviewCardProps {
	workspaceSlug: string;
	entry: IntegrationCatalogEntry;
	status?: ConnectionSyncStatus;
	notices?: readonly WorkspaceNotice[];
	hasFailedEvent?: boolean;
	statusState: LoadState;
	pending?: boolean;
	onSync: () => void;
}

export function WorkspaceIntegrationOverviewCard({
	workspaceSlug,
	entry,
	status,
	notices = NO_NOTICES,
	hasFailedEvent = false,
	statusState,
	pending = false,
	onSync,
}: WorkspaceIntegrationOverviewCardProps) {
	const detailTo = isKnownValue(DETAIL_ROUTE, entry.kind) ? DETAIL_ROUTE[entry.kind] : undefined;
	const isConnectionActive = entry.connectionState === "ACTIVE";
	const offersSync = entry.nextAction === "SYNC";
	const notEnabled = entry.noActionReason === "NOT_ENABLED";
	// The page has no control for a repair while the integration is off.
	const problems = new Map<string, { problem: ConnectionProblem; openedAt?: Date }>();
	if (entry.problem != null) {
		problems.set(entry.problem.type, { problem: entry.problem });
	}
	for (const notice of notices) {
		const problem = problems.get(notice.cause)?.problem ?? {
			type: notice.cause,
			action: notice.action,
		};
		problems.set(notice.cause, { problem, openedAt: notice.openedAt });
	}
	const repairable = notEnabled
		? undefined
		: (entry.problem ?? problems.values().next().value?.problem);
	const repairLabel = repairLinkLabel(repairable, entry.kind, entry.displayName);
	const Icon = getProviderIcon(entry.kind);
	const { personalSetup } = integrationDetail(entry.kind);

	return (
		<Card>
			<CardHeader>
				<CardTitle
					className="flex items-center gap-2"
					render={
						<h2>
							<Icon className="size-5" aria-hidden />
							{personalSetup === undefined ? entry.displayName : integrationPageTitle(entry.kind)}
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
				{[...problems.values()].map(({ problem, openedAt }) => (
					<CardConnectionProblem
						key={problem.type}
						entry={entry}
						problem={problem}
						openedAt={openedAt}
						notEnabled={notEnabled}
					/>
				))}
				{hasFailedEvent && <WorkspaceFailedEventsNotice workspaceSlug={workspaceSlug} />}
				{personalSetup !== undefined && !notEnabled ? (
					<p className="text-sm text-muted-foreground">{personalSetup}</p>
				) : (
					<OverviewBody
						workspaceSlug={workspaceSlug}
						entry={entry}
						detailTo={detailTo}
						isConnectionActive={isConnectionActive}
						status={status}
						statusState={statusState}
					/>
				)}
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

function CardConnectionProblem({
	entry,
	problem,
	openedAt,
	notEnabled,
}: {
	entry: IntegrationCatalogEntry;
	problem: ConnectionProblem;
	openedAt?: Date;
	notEnabled: boolean;
}) {
	const copy = connectionProblemCopy(problem, entry.kind, entry.displayName, notEnabled);
	const slackRefused = entry.kind === "SLACK" && problem.type === "CREDENTIAL_REFUSED";
	const title = slackRefused ? "Slack did not accept the token" : copy.title;
	const found = asDate(problem.since);
	const opened = asDate(openedAt);
	return (
		<Alert variant="warning">
			<TriangleAlertIcon />
			<AlertTitle>{title}</AlertTitle>
			<AlertDescription>
				<Collapsible>
					<CollapsibleSummary aria-label={`Connection details: ${title}`}>
						Connection details
					</CollapsibleSummary>
					<CollapsibleContent>
						<p>
							{copy.happened} {copy.repair} {copy.afterwards}
						</p>
						{slackRefused && opened !== undefined && (
							<p>
								If Slack ended access, open the Slack connection to check the deletion date. To keep
								the data, connect the same Slack workspace before that date.
							</p>
						)}
						{found !== undefined && found.getTime() !== opened?.getTime() && (
							<p>
								Found <RelativeTime value={found} />.
							</p>
						)}
						{opened !== undefined && (
							<p>
								Opened <RelativeTime value={opened} />.
							</p>
						)}
					</CollapsibleContent>
				</Collapsible>
			</AlertDescription>
		</Alert>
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
					<PlugZapIcon className="size-4" />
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
			<ResourceHealthLine status={status} />
			<WorkspaceActiveJobProgress job={status.activeJob} />
		</div>
	);
}
