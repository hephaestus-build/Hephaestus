import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { PlusIcon } from "lucide-react";
import { Fragment, useId, useState } from "react";
import { WorkspaceProviderResourceCleanups } from "@/routes/_authenticated/-provider-resource-cleanup";
import { retainedReadFailure } from "@/runtime/tanstack-query/retained-read";

import {
	getConnectionReviewsOptions,
	getLastChangeReviewOptions,
	getWorkspaceQueryKey,
	getWorkspaceSetupQueryKey,
	listWorkspacesQueryKey,
	setConnectionReviewsMutation,
} from "@/api/@tanstack/react-query.gen";
import type { ConnectionSyncStatus, SyncJob } from "@/api/types.gen";
import { ConnectionReviews } from "@/areas/connections/admin/integrations/ConnectionReviews";
import { syncPollInterval } from "@/areas/connections/lib/sync-poll";
import { panelState } from "@/lib/panel-state";
import { toast } from "@/lib/toast";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { AddEntryForm } from "@/areas/connections/admin/integrations/AddEntryForm";
import { connectionName } from "@/areas/connections/admin/integrations/connection-name";
import { AddProjectsDialog } from "@/areas/connections/admin/integrations/gitlab-projects/AddProjectsDialog";
import { isActiveSyncJob } from "@/areas/connections/admin/integrations/sync-format";
import { WorkspaceConnectionEntries } from "@/areas/connections/admin/integrations/WorkspaceConnectionEntries";
import { WorkspaceConnectionStateNotice } from "@/areas/connections/admin/integrations/WorkspaceConnectionStateNotice";
import { WorkspaceGitHubReconnect } from "@/areas/connections/admin/integrations/WorkspaceGitHubReconnect";
import { WorkspaceIntegrationErasing } from "@/areas/connections/admin/integrations/WorkspaceIntegrationErasing";
import { WorkspaceJobHistoryCard } from "@/areas/connections/admin/integrations/WorkspaceJobHistoryCard";
import { WorkspaceRepositoryDisconnect } from "@/areas/connections/admin/integrations/WorkspaceRepositoryDisconnect";
import {
	SCM_CONNECTION_HEADING_ID,
	WorkspaceRepositoryTokenSettings,
} from "@/areas/connections/admin/integrations/WorkspaceRepositoryTokenSettings";
import { WorkspaceSyncStatusHeader } from "@/areas/connections/admin/integrations/WorkspaceSyncStatusHeader";
import { useRepositoryConnection } from "@/areas/connections/hooks/use-repository-connection";
import {
	LevelHeader,
	type LevelHeaderProps,
} from "@/components/patterns/details/drawer/LevelHeader";
import { Button } from "@/components/ui/button";
import { DrawerBody } from "@/components/ui/drawer";
import { problemIsRetryable, problemDetailOf, stepUpChallengeOf } from "@/lib/problem-detail";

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

function ReviewSetup({
	workspaceSlug,
	connectionId,
	source,
	reading,
	reviewsEnabled,
}: NonNullable<ReturnType<typeof useRepositoryConnection>["reviewSetup"]>) {
	const id = useId();
	const client = useQueryClient();
	const path = { workspaceSlug, id: connectionId };
	const permissionOptions = getConnectionReviewsOptions({ path });
	const permission = useQuery({ ...permissionOptions, refetchOnMount: "always" });
	useQueryReadRefusal(permissionOptions.queryKey, permission.isError, permission.error);
	const latestOptions = getLastChangeReviewOptions({ path: { workspaceSlug, connectionId } });
	const latest = useQuery({
		...latestOptions,
		select: ({ change }) => {
			if (!change) {
				return change;
			}
			if (change.title === undefined || change.seenAt === undefined) {
				throw new Error("Missing change title or time");
			}
			return {
				title: change.title,
				url: change.url,
				seenAt: change.seenAt,
				status: change.status,
				explanation: change.explanation?.text,
			};
		},
		refetchOnMount: "always",
		refetchInterval: ({ state }) => {
			if (state.status === "error") {
				return false;
			}
			const change = state.data?.change;
			return syncPollInterval(
				change?.status === "QUEUED" || change?.status === "RUNNING" || change?.reason === "WAITING",
			);
		},
	});
	useQueryReadRefusal(latestOptions.queryKey, latest.isError, latest.error);
	const choice = useMutation({
		...setConnectionReviewsMutation(),
		onError: (error) => {
			if (!stepUpChallengeOf(error)) {
				toast.error("Couldn’t save the permission to comment", {
					description: problemDetailOf(error),
				});
			}
		},
		// A lost response can follow a committed choice. Read the stored permission and workspace together.
		onSettled: async () => {
			await Promise.all(
				[
					permissionOptions.queryKey,
					latestOptions.queryKey,
					getWorkspaceQueryKey({ path: { workspaceSlug } }),
					getWorkspaceSetupQueryKey({ path: { workspaceSlug } }),
					listWorkspacesQueryKey(),
				].map(async (queryKey) => client.invalidateQueries({ queryKey })),
			);
		},
	});
	const saving = choice.variables?.body.enabled === true ? "allow" : "private";
	return (
		<div id={id} tabIndex={-1}>
			{credentialConfirmation(choice, id) ?? (
				<ConnectionReviews
					source={source}
					reading={reading}
					permission={panelState(permission, ({ enabled }) =>
						permission.isFetchedAfterMount
							? { status: "ready" as const, enabled, reviewsEnabled }
							: { status: "loading" as const },
					)}
					latest={panelState(latest, (change) =>
						latest.isFetchedAfterMount
							? { status: "ready" as const, change }
							: { status: "loading" as const },
					)}
					saving={choice.isPending ? saving : undefined}
					onChange={(enabled) => choice.mutate({ path, body: { enabled } })}
				/>
			)}
		</div>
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

const PROJECT = { one: "project", many: "projects" };

/** Before Hephaestus reads each new project of the group, the admin says so. */
const FOLLOW_NEW = {
	title: "Add new projects from the group?",
	description:
		"From now on, Hephaestus adds the projects that it finds in the group, also projects created later. A project that you paused or removed is not added again. Members of the new projects join the workspace after the next sync.",
	action: "Add new projects",
};

function GitLabProjects({
	projects,
}: {
	projects: NonNullable<ReturnType<typeof useRepositoryConnection>["gitLabProjects"]>;
}) {
	return (
		<>
			<WorkspaceConnectionEntries
				noun={PROJECT}
				tool="GitLab"
				state={projects.state}
				entries={projects.entries}
				newEntries={projects.newProjects && { ...projects.newProjects, confirm: FOLLOW_NEW }}
				add={
					<Button size="sm" onClick={() => projects.onAddOpenChange(true)}>
						<PlusIcon data-icon="inline-start" />
						Add projects
					</Button>
				}
				pendingId={projects.pendingId}
				onPause={projects.onPause}
				onResume={projects.onResume}
				onAct={projects.onAct}
				ending={
					projects.endingId === undefined
						? undefined
						: { nativeId: projects.endingId, state: projects.ending }
				}
				onEndingChange={projects.onEndingChange}
				onEnd={projects.onEnd}
			/>
			<AddProjectsDialog
				candidates={projects.available}
				open={projects.addOpen}
				onOpenChange={projects.onAddOpenChange}
				onInclude={projects.onInclude}
			/>
		</>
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
	header: level,
}: ConnectionLevelProps) {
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
	const { label, hasConnection, gitHubRepositories, gitLabProjects } = scm;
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

				<Fragment key={connectionId}>
					{gitHubRepositories && (
						<GitHubRepositories
							repositories={gitHubRepositories}
							installationUrl={scm.installationUrl}
						/>
					)}

					{gitLabProjects && <GitLabProjects projects={gitLabProjects} />}
					{scm.reviewSetup && <ReviewSetup {...scm.reviewSetup} />}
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
