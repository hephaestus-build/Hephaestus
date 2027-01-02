import { useState } from "react";
import { syncStopped as stopsSync } from "@/modules/context/connections/live-connection";
import { WorkspaceProviderResourceCleanups } from "@/routes/_authenticated/-provider-resource-cleanup";
import { retainedReadFailure } from "@/runtime/tanstack-query/retained-read";
import { pauseSetup } from "./-PauseSetup";
import { ReviewSetup } from "./-ReviewSetup";

import type { ConnectionSyncStatus, SyncJob } from "@/api/types.gen";
import { useRepositoryConnection } from "@/app/connections/use-repository-connection";
import type { LevelHeaderProps } from "@/components/patterns/details/drawer/LevelHeader";
import { toolSource } from "@/domain/integrations/tools";
import { problemIsRetryable } from "@/lib/problem-detail";
import { connectionName } from "@/modules/context/connections/connection-name";
import { isActiveSyncJob } from "@/modules/context/connections/sync-format";
import { SYNC_HISTORY_ID } from "@/modules/context/connections/WorkspaceRepositoryConnection";
import {
	SCM_CONNECTION_HEADING_ID,
	WorkspaceRepositoryTokenSettings,
} from "@/modules/context/connections/WorkspaceRepositoryTokenSettings";
import { WorkspaceGitHubConnection } from "@/modules/context/integrations/github/connections/WorkspaceGitHubConnection";
import { WorkspaceGitLabConnection } from "@/modules/context/integrations/gitlab/connections/WorkspaceGitLabConnection";
import { useWorkspaceDetails } from "@/modules/organizations/workspaces/use-workspace-details";

import {
	credentialConfirmation,
	type useCredentialDraft,
} from "@/modules/accounts/signin/credential-confirmation";

import type { IntegrationsSearch } from "./-integrations-search";
import { MissingConnection } from "./-MissingConnection";
import { PeopleSetup } from "./-PeopleSetup";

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

export interface ConnectionLevelProps {
	workspaceSlug: string;
	/** Absent while a tool with one connection has none yet. */
	connectionId?: number;
	/** The tool of the level. It stays the same while the level is open, also when the connection goes. */
	kind: string;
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
	kind: tool,
	name,
	header: level,
}: ConnectionLevelProps) {
	const [receipt, setReceipt] = useState<{ connectionId?: number; job?: SyncJob }>({});
	const scm = useRepositoryConnection(slug, {
		workspace: useWorkspaceDetails(slug),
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
	const { kind, hasConnection, gitHubRepositories, gitLabProjects } = scm;
	const label = scm.entry?.displayName ?? name;
	// The form stands first when the admin must act on the token. Only a problem that stops the
	// sync says that the tool does not read: a shared or expiring token still works.
	const tokenRequired = scm.reconnectsWithToken || scm.problem?.action === "REPLACE_TOKEN";
	const syncStopped = stopsSync(scm.entry);
	// An installation of the GitHub App has no token here. The level draws a place for each part
	// that it gets, so a part that would render nothing is not passed.
	const hasToken =
		(scm.isConnectionActive || scm.reconnectsWithToken) &&
		kind !== undefined &&
		!scm.isManagedAtProvider;
	const token =
		confirmation ??
		(hasToken ? (
			<WorkspaceRepositoryTokenSettings
				key={`${slug}/${kind}/${scm.cleanupConnectionId ?? "new"}/${scm.reconnectsWithToken}`}
				{...scm.tokenSettingsProps}
				mustReplace={tokenRequired}
			/>
		) : undefined);

	if (scm.selectionMissing) {
		return <MissingConnection workspaceSlug={slug} connectionId={selectedId} header={level} />;
	}

	const shared = {
		level,
		// The level knows its tool before the connection is read, and when the read is refused.
		tool: toolSource(tool),
		account: scm.entry && connectionName(scm.entry.reference),
		loading: scm.entry === undefined && header.state.status === "loading",
		notice: hasConnection && scm.entry ? { problem: scm.problem, entry: scm.entry } : undefined,
		status: {
			label,
			...header,
			syncRun: { job: followedJob, details: runDetails, historyHref: `#${SYNC_HISTORY_ID}` },
		},
		syncStopped,
		erasing: scm.isErasing,
		token,
		tokenRequired,
		reviews: scm.reviewSetup && (
			<ReviewSetup
				key={connectionId}
				{...scm.reviewSetup}
				reading={syncStopped ? "stopped" : scm.reviewSetup.reading}
			/>
		),
		people: scm.peopleSetup && <PeopleSetup key={connectionId} {...scm.peopleSetup} />,
		history: hasConnection
			? {
					...history,
					jobs: history.jobs.map((job) => (job.id === followedJob?.id ? followedJob : job)),
					followedJobId: followedJob?.id,
				}
			: undefined,
		pause: pauseSetup(slug, scm.entry, name),
		disconnect: scm.disconnectProps,
		cleanup: typeof cleanupId === "number" && (
			<WorkspaceProviderResourceCleanups
				key={`${slug}/${cleanupId}`}
				workspaceSlug={slug}
				connectionId={cleanupId}
			/>
		),
	};
	// The tool of the level decides, not what has loaded: a level that changed its component would
	// lose the focus and what the admin typed.
	return tool === "GITLAB" ? (
		<WorkspaceGitLabConnection {...shared} projects={gitLabProjects} />
	) : (
		<WorkspaceGitHubConnection
			{...shared}
			repositories={gitHubRepositories}
			installationUrl={scm.installationUrl}
			reconnect={scm.gitHubReconnectProps}
		/>
	);
}
