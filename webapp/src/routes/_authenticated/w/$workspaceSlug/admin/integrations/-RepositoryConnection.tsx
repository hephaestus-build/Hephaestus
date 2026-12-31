import { Fragment, useState } from "react";
import { capitalise } from "@/lib/text";
import { WorkspaceProviderResourceCleanups } from "@/routes/_authenticated/-provider-resource-cleanup";
import { retainedReadFailure } from "@/runtime/tanstack-query/retained-read";

import type { ConnectionSyncStatus, SyncJob } from "@/api/types.gen";

import { AddEntryForm } from "@/areas/connections/admin/integrations/AddEntryForm";
import { connectionName } from "@/areas/connections/admin/integrations/connection-name";
import { isActiveSyncJob } from "@/areas/connections/admin/integrations/sync-format";
import { WorkspaceConnectionEntries } from "@/areas/connections/admin/integrations/WorkspaceConnectionEntries";
import { WorkspaceConnectionStateNotice } from "@/areas/connections/admin/integrations/WorkspaceConnectionStateNotice";
import { WorkspaceGitHubReconnect } from "@/areas/connections/admin/integrations/WorkspaceGitHubReconnect";
import { WorkspaceGitLabProjectSelection } from "@/areas/connections/admin/integrations/WorkspaceGitLabProjectSelection";
import { WorkspaceIntegrationErasing } from "@/areas/connections/admin/integrations/WorkspaceIntegrationErasing";
import { WorkspaceJobHistoryCard } from "@/areas/connections/admin/integrations/WorkspaceJobHistoryCard";
import { WorkspaceRepositoriesSettings } from "@/areas/connections/admin/integrations/WorkspaceRepositoriesSettings";
import { WorkspaceRepositoryDisconnect } from "@/areas/connections/admin/integrations/WorkspaceRepositoryDisconnect";
import {
	SCM_CONNECTION_HEADING_ID,
	WorkspaceRepositoryTokenSettings,
} from "@/areas/connections/admin/integrations/WorkspaceRepositoryTokenSettings";
import { WorkspaceStoppedGitLabProjects } from "@/areas/connections/admin/integrations/WorkspaceStoppedGitLabProjects";
import { WorkspaceSyncResourcesTable } from "@/areas/connections/admin/integrations/WorkspaceSyncResourcesTable";
import { WorkspaceSyncStatusHeader } from "@/areas/connections/admin/integrations/WorkspaceSyncStatusHeader";
import { useRepositoryConnection } from "@/areas/connections/hooks/use-repository-connection";
import {
	LevelHeader,
	type LevelHeaderProps,
} from "@/components/patterns/details/drawer/LevelHeader";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { DrawerBody } from "@/components/ui/drawer";
import { problemIsRetryable } from "@/lib/problem-detail";
import { useSearchState } from "@/lib/search-params";

import {
	credentialConfirmation,
	type useCredentialDraft,
} from "@/routes/_authenticated/-credential-confirmation";

import type { IntegrationsSearch } from "./-integrations-search";
import { MissingConnection } from "./-MissingConnection";

const SYNC_HISTORY_ID = "scm-sync-history";

const REPOSITORY = { one: "repository", many: "repositories" };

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

function ConnectionToken({
	workspaceSlug,
	scm,
	required,
}: {
	workspaceSlug: string;
	scm: ReturnType<typeof useRepositoryConnection>;
	required: boolean;
}) {
	const { kind } = scm;
	if (
		!(scm.isConnectionActive || scm.reconnectsWithToken) ||
		kind === undefined ||
		scm.isManagedAtProvider
	) {
		return null;
	}
	return (
		<WorkspaceRepositoryTokenSettings
			key={`${workspaceSlug}/${kind}/${scm.cleanupConnectionId ?? "new"}/${scm.reconnectsWithToken}`}
			{...scm.tokenSettingsProps}
			mustReplace={required}
		/>
	);
}

/** An installation of the GitHub App chooses its repositories in GitHub; a token connection here. */
function GitHubRepositories({
	repositories,
	installationUrl,
}: {
	repositories: NonNullable<ReturnType<typeof useRepositoryConnection>["gitHubRepositories"]>;
	installationUrl: string | undefined;
}) {
	return (
		<div className="space-y-4">
			<WorkspaceConnectionEntries
				noun={REPOSITORY}
				tool="GitHub"
				state={repositories.state}
				entries={repositories.entries}
				chosenInTool={repositories.chosenInGitHub ? { manageUrl: installationUrl } : undefined}
				pendingId={repositories.pendingId}
				onAct={repositories.onAct}
				ending={
					repositories.endingId === undefined
						? undefined
						: { nativeId: repositories.endingId, state: repositories.ending }
				}
				onEndingChange={repositories.onEndingChange}
				onEnd={repositories.onEnd}
			/>
			{!repositories.chosenInGitHub && repositories.state.status === "ready" && (
				<AddEntryForm
					noun={REPOSITORY.one}
					example="octocat/hello-world"
					onAdd={repositories.onAdd}
				/>
			)}
		</div>
	);
}

export interface ConnectionLevelProps {
	workspaceSlug: string;
	/** Absent while a tool with one connection has none yet. */
	connectionId?: number;
	/** The tool's name. */
	name: string;
	search: IntegrationsSearch;
	header: Pick<LevelHeaderProps, "nested" | "path">;
	draft: Parameters<typeof useCredentialDraft>[0];
	/** The level that added a connection names it, and the address then opens that connection. */
	onConnected?: (connectionId: number) => void;
}

export function RepositoryConnection({
	workspaceSlug: slug,
	connectionId: selectedId,
	search,
	header: level,
}: ConnectionLevelProps) {
	const { repository } = search;
	const setSearch = useSearchState();
	const [receipt, setReceipt] = useState<{ connectionId?: number; job?: SyncJob }>({});
	const scm = useRepositoryConnection(slug, {
		connectionId: selectedId,
		onJobReceived: (job, path) => {
			setReceipt((current) =>
				path.workspaceSlug === slug && current.connectionId === path.connectionId
					? { ...current, job: latestJob(job, current.job) }
					: current,
			);
		},
	});
	const confirmation = credentialConfirmation(scm.tokenWrite, SCM_CONNECTION_HEADING_ID);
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
	const cleanupId = scm.cleanupConnectionId ?? selectedId;
	const { label, hasConnection, gitHubRepositories } = scm;
	// A token that must be replaced stands under the message that says so. A healthy one is a row
	// after what the connection reads.
	const tokenRequired = scm.reconnectsWithToken || scm.problem?.action === "REPLACE_TOKEN";
	const token = confirmation ?? (
		<ConnectionToken workspaceSlug={slug} scm={scm} required={tokenRequired} />
	);

	if (scm.selectionMissing) {
		return <MissingConnection workspaceSlug={slug} connectionId={selectedId} header={level} />;
	}

	return (
		<>
			<LevelHeader
				{...level}
				current={label}
				title={scm.entry && connectionName(scm.entry.reference)}
			/>
			<DrawerBody className="space-y-6">
				{hasConnection && scm.entry && (
					<WorkspaceConnectionStateNotice problem={scm.problem} entry={scm.entry} />
				)}
				{tokenRequired && token}

				<WorkspaceSyncStatusHeader
					label={label}
					{...header}
					syncRun={{ job: followedJob, details: runDetails, historyHref: `#${SYNC_HISTORY_ID}` }}
				/>

				{scm.isErasing && <WorkspaceIntegrationErasing titleId={SCM_CONNECTION_HEADING_ID} />}

				{scm.gitHubReconnectProps && <WorkspaceGitHubReconnect {...scm.gitHubReconnectProps} />}

				{hasConnection && scm.kind !== "GITHUB" && (
					<Card>
						<CardHeader>
							<CardTitle render={<h2>{capitalise(scm.scope.one)} sync status</h2>} />
						</CardHeader>
						<CardContent>
							<WorkspaceSyncResourcesTable
								{...scm.syncResourcesProps}
								search={{
									query: repository ?? "",
									onChange: (query) => {
										void setSearch(
											(previous) => ({ ...previous, repository: query || undefined }),
											{
												replace: true,
											},
										);
									},
								}}
							/>
						</CardContent>
					</Card>
				)}

				<Fragment key={connectionId}>
					{gitHubRepositories && (
						<GitHubRepositories
							repositories={gitHubRepositories}
							installationUrl={scm.installationUrl}
						/>
					)}

					{scm.followsGitLabGroup && (
						<WorkspaceGitLabProjectSelection {...scm.projectSelectionProps} />
					)}

					{scm.monitorsRepositories && (
						<WorkspaceRepositoriesSettings {...scm.repositoriesSettingsProps} />
					)}

					{scm.followsGitLabGroup && (
						<WorkspaceStoppedGitLabProjects {...scm.stoppedProjectsProps} />
					)}
				</Fragment>

				{!tokenRequired && token}

				{hasConnection && (
					<section id={SYNC_HISTORY_ID} aria-label="Sync history">
						<WorkspaceJobHistoryCard
							{...history}
							jobs={history.jobs.map((job) => (job.id === followedJob?.id ? followedJob : job))}
							followedJobId={followedJob?.id}
						/>
					</section>
				)}
				{scm.disconnectProps && <WorkspaceRepositoryDisconnect {...scm.disconnectProps} />}
				{typeof cleanupId === "number" && (
					<WorkspaceProviderResourceCleanups
						key={`${slug}/${cleanupId}`}
						workspaceSlug={slug}
						connectionId={cleanupId}
					/>
				)}
			</DrawerBody>
		</>
	);
}
