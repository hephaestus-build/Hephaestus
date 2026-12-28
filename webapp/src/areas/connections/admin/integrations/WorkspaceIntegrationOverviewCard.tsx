import { Link } from "@tanstack/react-router";
import { ArrowRightIcon, TriangleAlertIcon } from "lucide-react";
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
import { SettingRow } from "@/components/patterns/forms/SettingGroup";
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
	primaryRepair?: boolean;
	onSync: () => void;
}

function connectionProblems(entry: IntegrationCatalogEntry, notices: readonly WorkspaceNotice[]) {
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

	return { problems, repairable, notEnabled };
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
	primaryRepair = true,
	onSync,
}: WorkspaceIntegrationOverviewCardProps) {
	const detailTo = isKnownValue(DETAIL_ROUTE, entry.kind) ? DETAIL_ROUTE[entry.kind] : undefined;

	const isConnectionActive = entry.connectionState === "ACTIVE";

	const { problems, repairable, notEnabled } = connectionProblems(entry, notices);
	const { personalSetup, activity } = integrationDetail(entry.kind);

	const Icon = getProviderIcon(entry.kind);
	const title = personalSetup === undefined ? entry.displayName : integrationPageTitle(entry.kind);

	const hasActivity =
		isConnectionActive &&
		!notEnabled &&
		(activity !== undefined ||
			latestPost !== undefined ||
			status?.lastSyncedResource != null ||
			(status?.successfulDays?.length ?? 0) > 0);
	let badge;
	if (isConnectionActive && status && !notEnabled) {
		badge = (
			<WorkspaceConnectionHealthBadge
				health={status.activeJob == null ? status.health : "SYNCING"}
				synced={status.lastSuccessfulSyncAt != null}
			/>
		);
	} else if (!isConnectionActive && personalSetup === undefined) {
		badge = <span className="font-normal text-muted-foreground">Not connected</span>;
	}
	let description;
	if (personalSetup !== undefined && !notEnabled) {
		description = personalSetup;
	} else if (isConnectionActive) {
		description = (
			<>
				<SyncSummary status={status} statusState={statusState} />
				{notEnabled && <p>{NO_ACTION_COPY.NOT_ENABLED}</p>}
			</>
		);
	} else if (entry.noActionReason === undefined) {
		description = activity;
	} else {
		description = <NextStep entry={entry} detailTo={detailTo} workspaceSlug={workspaceSlug} />;
	}
	return (
		<section className="min-w-0 text-sm">
			<Collapsible>
				<SettingRow
					media={<Icon />}
					label={
						<h2>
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
					}
					badge={badge}
					description={description}
				>
					{isConnectionActive ? (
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
							primaryRepair={primaryRepair}
						/>
					) : (
						personalSetup === undefined &&
						entry.noActionReason === undefined && (
							<NextStep entry={entry} detailTo={detailTo} workspaceSlug={workspaceSlug} />
						)
					)}
					{hasActivity ? (
						<CollapsibleSummary aria-label={`Activity for ${entry.displayName}`}>
							Activity
						</CollapsibleSummary>
					) : null}
				</SettingRow>
				{hasActivity ? (
					<ProviderActivity
						workspaceSlug={workspaceSlug}
						status={status}
						latestPost={latestPost}
						entry={entry}
					/>
				) : null}
			</Collapsible>
			{status?.activeJob && <WorkspaceActiveJobProgress job={status.activeJob} />}
			{(problems.size > 0 || hasFailedEvent) && (
				<div className="space-y-2 pt-3">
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
				</div>
			)}
		</section>
	);
}
function ProviderActivity({
	workspaceSlug,
	entry,
	status,
	latestPost,
}: Pick<
	WorkspaceIntegrationOverviewCardProps,
	"workspaceSlug" | "status" | "entry" | "latestPost"
>) {
	const now = useNow();
	const { activity } = integrationDetail(entry.kind);
	return (
		<CollapsibleContent>
			<div className="grid gap-3 pt-4 sm:grid-cols-3">
				{activity !== undefined && (
					<p className="text-muted-foreground sm:col-span-3">{activity}</p>
				)}
				{status?.lastSyncedResource?.lastSyncedAt && (
					<div>
						<p className="text-xs text-muted-foreground">Last read</p>
						<p className="flex flex-wrap items-baseline gap-x-1.5">
							<span className="font-medium wrap-anywhere">{status.lastSyncedResource.name}</span>
							<RelativeTime value={status.lastSyncedResource.lastSyncedAt} />
						</p>
					</div>
				)}
				{latestPost && (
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
				{status?.successfulDays && status.successfulDays.length > 0 && (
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
		</CollapsibleContent>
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
	primaryRepair,
	notEnabled,
}: Pick<
	WorkspaceIntegrationOverviewCardProps,
	"workspaceSlug" | "entry" | "status" | "statusState" | "onSync"
> & {
	detailTo?: DetailRoute;
	repairable?: ConnectionProblem;
	primaryRepair: boolean;
	notEnabled: boolean;
	pending: boolean;
}) {
	const needsSelection =
		!notEnabled &&
		!repairable &&
		statusState.status === "ready" &&
		status?.activeJob == null &&
		status?.resourceCounts.total === 0 &&
		(entry.kind === "SLACK" || entry.kind === "OUTLINE");
	const repairLabel = needsSelection
		? `Choose ${integrationDetail(entry.kind).resource.many}`
		: repairLinkLabel(repairable, entry.kind, entry.displayName);
	const repairVariant = primaryRepair && repairable ? "default" : "outline";
	return (
		<div className="flex flex-wrap items-center gap-2 @3xl/surface:justify-end">
			{/* This card's trigger only ever enqueues a reconciliation, so that is what it announces. */}
			{!needsSelection &&
				entry.nextAction === "SYNC" &&
				status &&
				statusState.status === "ready" && (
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
							variant: repairLabel === undefined ? "ghost" : repairVariant,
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

interface NextStepProps {
	workspaceSlug: string;
	entry: IntegrationCatalogEntry;
	detailTo: DetailRoute | undefined;
}

/** A problem needs no words here: the notice above explains it. */
const NO_ACTION_COPY = {
	ERASING: "Hephaestus is still erasing the data. It tries again every few minutes.",
	NOT_ENABLED: "Not enabled on this instance. Ask your instance operator to enable it.",
	CHOSEN_WITH_WORKSPACE: "A workspace keeps the source control that it was created with.",
	PROBLEM: undefined,
} satisfies Record<IntegrationNoActionReason, string | undefined>;

function NextStep({ entry, detailTo, workspaceSlug }: NextStepProps) {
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
		<Link
			to={detailTo}
			params={{ workspaceSlug }}
			className={buttonVariants({ size: "sm", variant: "outline" })}
		>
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

function SyncSummary({
	status,
	statusState,
}: Pick<WorkspaceIntegrationOverviewCardProps, "status" | "statusState">) {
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
		<div className="flex flex-wrap items-baseline gap-x-4 gap-y-1">
			<ResourceHealthLine status={status} />
			<span className="inline-flex items-baseline gap-1">
				{status.lastSuccessfulSyncAt ? (
					<>
						<span>Last synced</span>
						<RelativeTime
							value={status.lastSuccessfulSyncAt}
							tone={freshnessTone(status.freshness)}
						/>
					</>
				) : (
					neverSyncedLabel(status.health)
				)}
			</span>
			<span className="inline-flex items-baseline gap-1">
				{status.lastEventProcessedAt ? (
					<>
						<span>Last event</span>
						<RelativeTime value={status.lastEventProcessedAt} />
					</>
				) : (
					"No events received yet"
				)}
			</span>
		</div>
	);
}
