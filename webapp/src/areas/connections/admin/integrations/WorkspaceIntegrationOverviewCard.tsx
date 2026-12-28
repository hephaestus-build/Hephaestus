import { Link } from "@tanstack/react-router";
import { ArrowRightIcon, PlugZapIcon, TriangleAlertIcon } from "lucide-react";
import type {
	ConnectionProblem,
	ConnectionSyncStatus,
	IntegrationCatalogEntry,
	LatestFeedbackPost,
	IntegrationNoActionReason,
	WorkspaceNotice,
} from "@/api/types.gen";
import { getProviderIcon } from "@/components/icons/integration-provider-icons";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { BucketBars } from "@/components/patterns/metrics/BucketBars";
import { weekBuckets } from "@/components/patterns/metrics/week-buckets";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor, isKnownValue } from "@/components/patterns/status/status-def";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { buttonVariants } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { useNow } from "@/hooks/use-now";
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
	latestPost?: LatestFeedbackPost;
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
	latestPost,
	notices = NO_NOTICES,
	hasFailedEvent = false,
	statusState,
	pending = false,
	onSync,
}: WorkspaceIntegrationOverviewCardProps) {
	const detailTo = isKnownValue(DETAIL_ROUTE, entry.kind) ? DETAIL_ROUTE[entry.kind] : undefined;

	const isConnectionActive = entry.connectionState === "ACTIVE";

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

	const { personalSetup, activity } = integrationDetail(entry.kind);

	return (
		<section className="grid min-w-0 items-start gap-3 py-5 text-sm @3xl/surface:grid-cols-[11rem_minmax(0,1fr)_auto]">
			<ProviderStatus
				workspaceSlug={workspaceSlug}
				entry={entry}
				detailTo={detailTo}
				status={status}
				isConnectionActive={isConnectionActive}
				notEnabled={notEnabled}
			/>
			<div className="flex min-w-0 flex-col gap-2">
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
				{activity !== undefined &&
					!notEnabled &&
					(isConnectionActive ||
						entry.nextAction === "CONNECT" ||
						entry.nextAction === "RECONNECT") && (
						<p className="text-muted-foreground">{activity}</p>
					)}
				{isConnectionActive && !notEnabled && latestPost && (
					<div>
						<p className="text-xs text-muted-foreground">Last posted</p>
						<p className="flex flex-wrap items-baseline gap-x-1.5">
							<Link
								to="/w/$workspaceSlug/admin/practices/reviews/feedback"
								params={{ workspaceSlug }}
								search={{ feedbackId: latestPost.feedbackId }}
								className="font-medium wrap-anywhere underline-offset-4 hover:underline"
							>
								{latestPost.item?.title ?? latestPost.item?.label ?? "View feedback"}
							</Link>
							<RelativeTime value={latestPost.postedAt} />
						</p>
					</div>
				)}
			</div>
			{isConnectionActive && (
				<ProviderActions
					workspaceSlug={workspaceSlug}
					entry={entry}
					status={status}
					statusState={statusState}
					notEnabled={notEnabled}
					pending={pending}
					onSync={onSync}
					detailTo={detailTo}
					repairable={repairable}
				/>
			)}
		</section>
	);
}

function ProviderStatus({
	workspaceSlug,
	entry,
	detailTo,
	status,
	isConnectionActive,
	notEnabled,
}: Omit<OverviewBodyProps, "statusState"> & { notEnabled: boolean }) {
	const now = useNow();
	const Icon = getProviderIcon(entry.kind);
	const title =
		integrationDetail(entry.kind).personalSetup === undefined
			? entry.displayName
			: integrationPageTitle(entry.kind);
	return (
		<div className="flex flex-wrap items-center gap-2 @3xl/surface:flex-col @3xl/surface:items-start">
			<h2 className="flex items-center gap-2 text-base font-medium">
				<Icon className="size-5" aria-hidden />
				{isConnectionActive && detailTo ? (
					<Link
						className="text-foreground underline decoration-muted-foreground/50 underline-offset-4"
						to={detailTo}
						params={{ workspaceSlug }}
					>
						{entry.displayName}
					</Link>
				) : (
					title
				)}
			</h2>
			{status && !notEnabled && (
				<WorkspaceConnectionHealthBadge
					health={status.activeJob == null ? status.health : "SYNCING"}
					synced={status.lastSuccessfulSyncAt != null}
				/>
			)}
			{isConnectionActive &&
				!notEnabled &&
				status?.successfulDays &&
				status.successfulDays.length > 0 && (
					<div className="w-full max-w-40">
						<BucketBars
							name={`${entry.displayName} successful syncs`}
							bucket="DAY"
							span={undefined}
							rows={weekBuckets(status.successfulDays, now)}
							inspectable
							showAxis={false}
							fill="var(--color-muted-foreground)"
						/>
						<p className="text-xs text-muted-foreground">Successful syncs · 7 days</p>
					</div>
				)}
		</div>
	);
}
function ProviderActions({
	workspaceSlug,
	entry,
	detailTo,
	status,
	statusState,
	pending,
	onSync,
	repairable,
	notEnabled,
}: Pick<
	WorkspaceIntegrationOverviewCardProps,
	"workspaceSlug" | "entry" | "status" | "statusState" | "onSync"
> & {
	detailTo?: DetailRoute;
	repairable?: ConnectionProblem;
	notEnabled: boolean;
	pending: boolean;
}) {
	const repairLabel = repairLinkLabel(repairable, entry.kind, entry.displayName);
	return (
		<div className="flex flex-wrap items-center gap-2 @3xl/surface:justify-end">
			{/* This card's trigger only ever enqueues a reconciliation, so that is what it announces. */}
			{entry.nextAction === "SYNC" && status && statusState.status === "ready" && (
				<WorkspaceSyncNowButton
					onClick={onSync}
					triggeringType={pending ? "RECONCILIATION" : null}
					activeJob={status.activeJob}
					// Only a stopping reconciliation is this trigger's to retry; a backfill or initial
					// sync stays with its detail page.
					onRecover={
						status.activeJob?.cancelRequested === true && status.activeJob.type === "RECONCILIATION"
							? onSync
							: undefined
					}
				/>
			)}
			{detailTo !== undefined &&
				(repairLabel !== undefined ||
					repairable !== undefined ||
					status?.activeJob != null ||
					notEnabled) && (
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
		</div>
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
				{slackRefused && !notEnabled && (
					<p>Reconnect the same Slack workspace to resume reading messages.</p>
				)}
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
			<div className="flex flex-wrap items-center justify-between gap-2">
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
		<div className="space-y-3 text-sm">
			<dl className="grid gap-x-4 gap-y-3 sm:grid-cols-3">
				<div>
					<dt className="text-xs text-muted-foreground">Reads</dt>
					<dd>
						<ResourceHealthLine status={status} />
					</dd>
				</div>
				<div>
					<dt className="text-xs text-muted-foreground">Last synced</dt>
					<dd>
						{status.lastSuccessfulSyncAt ? (
							<RelativeTime
								value={status.lastSuccessfulSyncAt}
								tone={freshnessTone(status.freshness)}
							/>
						) : (
							neverSyncedLabel(status.health)
						)}
					</dd>
				</div>
				<div>
					<dt className="text-xs text-muted-foreground">Last event</dt>
					<dd>
						{status.lastEventProcessedAt ? (
							<RelativeTime value={status.lastEventProcessedAt} />
						) : (
							"No events received yet"
						)}
					</dd>
				</div>
			</dl>
			{status.lastSyncedResource?.lastSyncedAt && (
				<div>
					<p className="text-xs text-muted-foreground">Last read</p>
					<p className="flex flex-wrap items-baseline gap-x-1.5">
						<span className="font-medium wrap-anywhere">{status.lastSyncedResource.name}</span>
						<RelativeTime value={status.lastSyncedResource.lastSyncedAt} />
					</p>
				</div>
			)}
			<WorkspaceActiveJobProgress job={status.activeJob} />
		</div>
	);
}
