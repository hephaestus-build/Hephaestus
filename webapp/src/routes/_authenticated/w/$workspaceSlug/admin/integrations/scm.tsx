import { createFileRoute } from "@tanstack/react-router";
import { Fragment, useState } from "react";
import { z } from "zod";
import { capitalise } from "@/lib/text";
import { credentialConfirmation } from "@/routes/_authenticated/-credential-confirmation";
import {
	MissingConnection,
	WorkspaceProviderResourceCleanups,
} from "@/routes/_authenticated/-provider-resource-cleanup";
import { retainedReadFailure } from "@/runtime/tanstack-query/retained-read";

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
import { PageBack, workspaceIntegrationsBackParent } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { buttonVariants } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { OutboundMark } from "@/components/ui/inline-link";
import { workspaceAdminHead } from "@/lib/page-title";
import { problemIsRetryable } from "@/lib/problem-detail";
import { useSearchState } from "@/lib/search-params";

import { useConnectResult } from "./-connect-result";
import { connectionSearch, connectResultSearch } from "./-connect-result-search";
import { ScmConnectPage } from "./-ScmConnectPage";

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
		...connectionSearch,
		connect: z.enum(["GITHUB", "GITLAB"]).optional(),
		repository: z.string().min(1).optional().catch(undefined),
		...connectResultSearch,
	}),
	head: workspaceAdminHead("Source control"),
	loaderDeps: ({ search }) => ({ gitLab: search.connect === "GITLAB" }),
	loader: async (options) => {
		if (!options.deps.gitLab) {
			return null;
		}
		const { credentialLoader } = await import("@/routes/_authenticated/-credential-loader");
		return credentialLoader(options);
	},
	remountDeps: ({ params, search }) => [params.workspaceSlug, search.connectionId, search.connect],
	gcTime: 0,
	component: ScmIntegrationPage,
});

function ScmIntegrationPage() {
	const { workspaceSlug: slug } = Route.useParams();
	const search = Route.useSearch();
	const draft = Route.useLoaderData();
	if (search.connect !== undefined) {
		if (search.connectionId !== undefined || search.cleanupConnection !== undefined) {
			return <MissingConnection workspaceSlug={slug} />;
		}
		return <ScmConnectPage workspaceSlug={slug} kind={search.connect} draft={draft} />;
	}
	return <ScmConnectionPage />;
}

function ScmConnectionPage() {
	const { workspaceSlug: slug } = Route.useParams();
	const search = Route.useSearch();
	const { repository, cleanupConnection } = search;
	const setSearch = useSearchState();
	const [receipt, setReceipt] = useState<{ connectionId?: number; job?: SyncJob }>({});
	const scm = useScmIntegration(slug, {
		connectionId: search.connectionId,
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

	if (scm.selectionMissing) {
		return <MissingConnection workspaceSlug={slug} cleanupConnection={search.cleanupConnection} />;
	}

	return (
		<PageLayout>
			<PageHeader
				back={<PageBack parent={workspaceIntegrationsBackParent(slug)} />}
				title={label}
				description={`Connection health, ${scm.scope.many} and sync activity for this workspace’s ${label} connection.`}
			/>

			{hasConnection && scm.entry && (
				<WorkspaceConnectionStateNotice problem={scm.problem} entry={scm.entry} />
			)}

			<WorkspaceSyncStatusHeader
				label={label}
				actions={
					scm.installationUrl === undefined ? undefined : (
						<a
							href={scm.installationUrl}
							target="_blank"
							rel="noreferrer"
							className={buttonVariants({ variant: "outline", size: "sm" })}
						>
							Manage installation on GitHub
							<OutboundMark />
						</a>
					)
				}
				{...header}
				syncRun={{ job: followedJob, details: runDetails, historyHref: `#${SYNC_HISTORY_ID}` }}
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
						<CardTitle render={<h2>{capitalise(scm.scope.one)} sync state</h2>} />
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

			<Fragment key={connectionId}>
				{scm.followsGitLabGroup && (
					<WorkspaceGitLabProjectSelection {...scm.projectSelectionProps} />
				)}

				{isConnectionActive && !isManagedAtProvider && (
					<WorkspaceRepositoriesSettings {...scm.repositoriesSettingsProps} />
				)}

				{scm.followsGitLabGroup && <WorkspaceStoppedGitLabProjects {...scm.stoppedProjectsProps} />}
			</Fragment>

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
