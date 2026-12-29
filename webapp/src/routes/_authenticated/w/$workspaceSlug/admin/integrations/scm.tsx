import { createFileRoute, redirect } from "@tanstack/react-router";
import { useState } from "react";
import { z } from "zod";
import { credentialConfirmation } from "@/routes/_authenticated/-credential-confirmation";
import { WorkspaceProviderResourceCleanups } from "@/routes/_authenticated/-provider-resource-cleanup";
import { retainedReadFailure } from "@/runtime/tanstack-query/retained-read";

import { getWorkspaceOptions } from "@/api/@tanstack/react-query.gen";
import type { ConnectionSyncStatus, SyncJob } from "@/api/types.gen";

import { isActiveSyncJob } from "@/areas/connections/admin/integrations/sync-format";
import { WorkspaceConnectionStateNotice } from "@/areas/connections/admin/integrations/WorkspaceConnectionStateNotice";
import { WorkspaceGitHubReconnect } from "@/areas/connections/admin/integrations/WorkspaceGitHubReconnect";
import { WorkspaceGitLabProjectSelection } from "@/areas/connections/admin/integrations/WorkspaceGitLabProjectSelection";
import { WorkspaceIntegrationErasing } from "@/areas/connections/admin/integrations/WorkspaceIntegrationErasing";
import { WorkspaceJobHistoryCard } from "@/areas/connections/admin/integrations/WorkspaceJobHistoryCard";
import { WorkspaceRepositoriesSettings } from "@/areas/connections/admin/integrations/WorkspaceRepositoriesSettings";
import { WorkspaceScmDisconnect } from "@/areas/connections/admin/integrations/WorkspaceScmDisconnect";
import {
	SCM_CONNECTION_HEADING_ID,
	WorkspaceScmTokenSettings,
} from "@/areas/connections/admin/integrations/WorkspaceScmTokenSettings";
import { WorkspaceStoppedGitLabProjects } from "@/areas/connections/admin/integrations/WorkspaceStoppedGitLabProjects";
import { WorkspaceSyncResourcesTable } from "@/areas/connections/admin/integrations/WorkspaceSyncResourcesTable";
import { WorkspaceSyncStatusHeader } from "@/areas/connections/admin/integrations/WorkspaceSyncStatusHeader";
import { useScmIntegration } from "@/areas/connections/hooks/use-scm-integration";
import { scmProviderOf } from "@/areas/connections/lib/scm-provider";
import { PageBack, workspaceIntegrationsBackParent } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { buttonVariants } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { OutboundMark } from "@/components/ui/inline-link";
import { useRetryView } from "@/hooks/use-retry-view";
import { workspaceAdminHead } from "@/lib/page-title";
import { problemIsRetryable } from "@/lib/problem-detail";
import { useSearchState } from "@/lib/search-params";

import { useConnectResult } from "./-connect-result";
import { connectResultSearch } from "./-connect-result-search";

const SYNC_HISTORY_ID = "scm-sync-history";

// The status and history reads can arrive in either order. The same run cannot go backwards.
function runStage(job: SyncJob) {
	if (!isActiveSyncJob(job)) {
		return 3;
	}
	if (job.cancelRequested) {
		return 2;
	}
	return job.status === "RUNNING" ? 1 : 0;
}

function latestJob(job: SyncJob, ...candidates: (SyncJob | undefined)[]) {
	let latest = job;
	for (const candidate of candidates) {
		if (candidate?.id === job.id && runStage(candidate) >= runStage(latest)) {
			latest = candidate;
		}
	}
	return latest;
}

function followSyncJob(
	knownJob: SyncJob | undefined,
	status: ConnectionSyncStatus | undefined,
	history: SyncJob[],
) {
	const activeJob = status?.activeJob;
	const latest =
		knownJob &&
		latestJob(
			knownJob,
			history.find((job) => job.id === knownJob.id),
			status?.lastJob,
			activeJob,
		);
	if (!activeJob || activeJob.id === latest?.id || (latest && isActiveSyncJob(latest))) {
		return latest;
	}
	return latestJob(
		activeJob,
		history.find((job) => job.id === activeJob.id),
		activeJob,
	);
}

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/integrations/scm")({
	validateSearch: z.object({
		cleanupConnection: z.number().int().positive().optional().catch(undefined),
		repository: z.string().min(1).optional().catch(undefined),
		...connectResultSearch,
	}),
	// The tab names the provider, as the sidebar link and the heading do. The workspace gate usually
	// knows it; when its list read failed, the scoped details the page reads anyway supply it.
	loader: async ({ context, params }) => {
		const known = context.workspace?.providerType ?? context.administrationWorkspace?.kind;
		if (known !== undefined) {
			return { workspaceKind: known };
		}
		const details = await context.queryClient
			.query({ ...getWorkspaceOptions({ path: params }), staleTime: "static", retry: false })
			.catch(() => undefined);
		if (details !== undefined && details.accountLogin === undefined) {
			throw redirect({ to: "/w/$workspaceSlug/admin/integrations", params });
		}
		return { workspaceKind: details?.kind };
	},
	head: ({ loaderData }) => workspaceAdminHead(scmProviderOf(loaderData?.workspaceKind).label)(),
	remountDeps: ({ params }) => params.workspaceSlug,
	component: ScmIntegrationPage,
});

function ScmIntegrationPage() {
	const { workspaceSlug: slug } = Route.useParams();
	const search = Route.useSearch();
	const { repository, cleanupConnection } = search;
	const setSearch = useSearchState();
	const [receipt, setReceipt] = useState<{ connectionId?: number; job?: SyncJob }>({});
	const scm = useScmIntegration(slug, {
		confirmsConnect: search.status === "success",
		onJobReceived: (job, path) => {
			setReceipt((current) =>
				path.workspaceSlug === slug && current.connectionId === path.connectionId
					? { ...current, job: latestJob(job, current.job) }
					: current,
			);
		},
	});
	const confirmation = credentialConfirmation(scm.tokenWrite, SCM_CONNECTION_HEADING_ID);
	// Only GitHub connects at the provider. GitLab connects with a token on this page.
	useConnectResult("GitHub", search, scm.connectionStored);
	const { syncStatusHeaderProps: header, jobHistoryProps: history, connectionId } = scm;
	const canReadRun = header.state.status !== "error" || problemIsRetryable(header.state.error);
	const status = header.state.status === "error" ? undefined : header.status;
	const knownJob = receipt.connectionId === connectionId ? receipt.job : undefined;
	const followedJob = canReadRun ? followSyncJob(knownJob, status, history.jobs) : undefined;
	if (receipt.connectionId !== connectionId || receipt.job !== followedJob) {
		setReceipt({ connectionId, job: followedJob });
	}

	let runDetails: string | undefined;
	if (followedJob) {
		if (header.state.status === "error") {
			runDetails = "Details could not load. Status unconfirmed.";
		} else if (retainedReadFailure(history.state)) {
			runDetails = "Details could not load.";
		} else if (
			history.state.status === "ready" &&
			(header.pendingCommand == null || header.pendingCommand === "CANCEL") &&
			!history.jobs.some((job) => job.id === followedJob.id)
		) {
			runDetails = "This run is outside this page.";
		}
	}
	const cleanupId = cleanupConnection ?? scm.cleanupConnectionId;
	const { kind, label, hasConnection, isConnectionActive, isManagedAtProvider } = scm;

	// A Retry holds what the reads showed, never the actions: a sync or cancel answers while it runs.
	const { pendingCommand, onSync, onBackfill, onCancel, ...headerReads } = header;
	const { view: shownHeader, failure: headerRetry } = useRetryView(
		slug,
		{
			connectionId,
			label,
			header: headerReads,
			managesInstallation: scm.managesInstallation,
			syncRun: { job: followedJob, details: runDetails, historyHref: `#${SYNC_HISTORY_ID}` },
		},
		scm.syncHeaderRetry,
	);

	return (
		<PageLayout>
			<PageHeader
				back={<PageBack parent={workspaceIntegrationsBackParent(slug)} />}
				title={label}
				description={`Connection health, repositories and sync activity for this workspace’s ${label} connection.`}
			/>

			{hasConnection && kind && (
				<WorkspaceConnectionStateNotice problem={scm.problem} kind={kind} displayName={label} />
			)}

			<WorkspaceSyncStatusHeader
				key={shownHeader.connectionId}
				label={shownHeader.label}
				actions={
					shownHeader.managesInstallation ? (
						<a
							href="https://github.com/settings/installations"
							target="_blank"
							rel="noreferrer"
							className={buttonVariants({ variant: "outline", size: "sm" })}
						>
							Manage installation on GitHub
							<OutboundMark />
						</a>
					) : undefined
				}
				{...shownHeader.header}
				pendingCommand={pendingCommand}
				onSync={onSync}
				onBackfill={onBackfill}
				onCancel={onCancel}
				state={
					shownHeader.header.state.status === "error" && headerRetry
						? {
								...shownHeader.header.state,
								pending: headerRetry.pending,
								onRetry: headerRetry.onRetry,
							}
						: shownHeader.header.state
				}
				syncRun={shownHeader.syncRun}
			/>

			{scm.isErasing && <WorkspaceIntegrationErasing titleId={SCM_CONNECTION_HEADING_ID} />}

			{confirmation}
			{!confirmation &&
				(isConnectionActive || scm.reconnectsWithToken) &&
				kind &&
				!isManagedAtProvider && (
					<WorkspaceScmTokenSettings
						key={`${slug}/${kind}/${scm.cleanupConnectionId ?? "new"}/${scm.reconnectsWithToken}`}
						{...scm.tokenSettingsProps}
					/>
				)}

			{scm.gitHubReconnectProps && <WorkspaceGitHubReconnect {...scm.gitHubReconnectProps} />}

			{hasConnection && (
				<Card>
					<CardHeader>
						<CardTitle render={<h2>Repository sync state</h2>} />
					</CardHeader>
					<CardContent>
						<WorkspaceSyncResourcesTable
							{...scm.syncResourcesProps}
							search={{
								query: repository ?? "",
								onChange: (query) => {
									void setSearch((previous) => ({ ...previous, repository: query || undefined }), {
										replace: true,
									});
								},
							}}
						/>
					</CardContent>
				</Card>
			)}

			{scm.followsGitLabGroup && <WorkspaceGitLabProjectSelection {...scm.projectSelectionProps} />}

			{isConnectionActive && !isManagedAtProvider && (
				<WorkspaceRepositoriesSettings {...scm.repositoriesSettingsProps} />
			)}

			{scm.followsGitLabGroup && <WorkspaceStoppedGitLabProjects {...scm.stoppedProjectsProps} />}

			{hasConnection && (
				<section id={SYNC_HISTORY_ID} aria-label="Sync history">
					<WorkspaceJobHistoryCard
						{...history}
						jobs={history.jobs.map((job) => (job.id === followedJob?.id ? followedJob : job))}
						followedJobId={followedJob?.id}
					/>
				</section>
			)}
			{scm.disconnectProps && <WorkspaceScmDisconnect {...scm.disconnectProps} />}
			{typeof cleanupId === "number" && (
				<WorkspaceProviderResourceCleanups
					key={`${slug}/${cleanupId}`}
					workspaceSlug={slug}
					connectionId={cleanupId}
				/>
			)}
		</PageLayout>
	);
}
