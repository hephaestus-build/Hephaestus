import { useMutation, useQuery, useQueryClient, type UseQueryResult } from "@tanstack/react-query";
import type { ComponentProps } from "react";
import { toast } from "@/lib/toast";

import type { IntegrationCatalogEntry, Workspace } from "@/api/types.gen";
import { problemIsRetryable, problemDetailOf } from "@/lib/problem-detail";
import {
	connectionCatalog,
	connectionDetail,
} from "@/modules/context/connections/connection-cache";
import {
	endConnection,
	connectWithCredential,
	replaceCredential,
} from "@/modules/context/connections/connection-changes-cache";
import { disconnectTargetOf } from "@/modules/context/connections/disconnect-target";
import {
	liveConnectionId,
	selectedConnection,
} from "@/modules/context/connections/live-connection";
import { reviewReading } from "@/modules/context/connections/review-reading";
import {
	connectionScope,
	scmSettings,
	installationUrl,
} from "@/modules/context/connections/settings";
import type { WorkspaceConnectionDisconnectProps } from "@/modules/context/connections/WorkspaceConnectionDisconnect";
import type { WorkspaceRepositoryTokenSettings } from "@/modules/context/connections/WorkspaceRepositoryTokenSettings";
import {
	connectionRepositoriesKey,
	useConnectionRepositories,
	useGitHubReconnect,
} from "@/modules/context/integrations/github/connections/use-connection-repositories";
import {
	connectionProjectsKey,
	useConnectionProjects,
} from "@/modules/context/integrations/gitlab/connections/use-connection-projects";
import { workspaceSetup } from "@/modules/context/queries/setup/setup-cache";
import {
	type ConnectionSyncOptions,
	useConnectionSync,
} from "@/modules/context/sync/use-connection-sync";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { refreshAfterSync } from "./refresh-after-sync";

/** Whether a failed refresh can be retried, so the data this key last read still stands beside it. */
function refreshRetryable(query: { isRefetchError: boolean; error: unknown }) {
	return query.isRefetchError && problemIsRetryable(query.error);
}

function readRefused(state: { status: string; error: unknown } | undefined) {
	return state?.status === "error" && !problemIsRetryable(state.error);
}

function useScmCredentialMetadata(
	workspaceSlug: string,
	entry: IntegrationCatalogEntry | undefined,
) {
	const connectionQueryOptions = connectionDetail({ workspaceSlug, id: entry?.connectionId ?? -1 });
	const readsGitLabDetail =
		scmSettings(entry?.kind)?.checksExpiry === true && liveConnectionId(entry) !== undefined;
	const connectionQuery = useQuery({
		...connectionQueryOptions,
		enabled: readsGitLabDetail,
		refetchInterval: 60_000,
	});
	useQueryReadRefusal(
		connectionQueryOptions.queryKey,
		connectionQuery.isError,
		connectionQuery.error,
	);
	// A disabled query can still contain a previous result. GitLab detail also owns a cleared warning.
	const gitLabDetail =
		readsGitLabDetail &&
		connectionQuery.data?.id === entry?.connectionId &&
		connectionQuery.data?.kind === entry?.kind &&
		(!connectionQuery.isError || refreshRetryable(connectionQuery))
			? connectionQuery.data
			: undefined;
	return {
		queryKey: connectionQueryOptions.queryKey,
		problem: gitLabDetail ? gitLabDetail.problem : entry?.problem,
		token: {
			tokenExpiresAt: gitLabDetail?.tokenExpiresAt,
			tokenExpiryCheckedAt: gitLabDetail?.tokenExpiryCheckedAt,
			isLoadingTokenMetadata: connectionQuery.isLoading,
			tokenMetadataError: readsGitLabDetail ? connectionQuery.error : null,
		},
	};
}

/** The workspace as the page reads it. A change of connection can change its sites. */
interface ConnectedWorkspace {
	query: UseQueryResult<Workspace, unknown>;
	refresh: () => Promise<void>;
}

export function useRepositoryConnection(
	workspaceSlug: string,
	{
		onJobReceived,
		connectionId: selectedId,
		workspace,
	}: {
		workspace: ConnectedWorkspace;
		connectionId?: number;
		onJobReceived?: ConnectionSyncOptions["onJobReceived"];
	},
) {
	const queryClient = useQueryClient();

	const { query: workspaceQuery } = workspace;
	const workspaceData =
		!workspaceQuery.isError || refreshRetryable(workspaceQuery) ? workspaceQuery.data : undefined;

	const catalogQueryOptions = connectionCatalog(workspaceSlug);
	const catalogQuery = useQuery(catalogQueryOptions);
	useQueryReadRefusal(catalogQueryOptions.queryKey, catalogQuery.isError, catalogQuery.error);
	// A refused lookup withdraws the connection it last read at once, before its entry is evicted, so
	// nothing the connection owns stays actionable. An outage keeps it, with the failure in the header.
	const catalog =
		!catalogQuery.isError || refreshRetryable(catalogQuery) ? catalogQuery.data : undefined;
	const selected = selectedConnection(
		catalog,
		selectedId,
		(row) => row.connectionId !== undefined && scmSettings(row.kind) !== undefined,
	);
	const entry = workspaceData && selected;
	const scm = scmSettings(entry?.kind);
	const kind = scm?.kind;
	const scope = connectionScope(entry);

	const isManagedAtProvider = entry?.managedAtProvider === true;
	const connectionId = liveConnectionId(entry);
	const hasConnection = connectionId !== undefined;
	const isConnectionActive =
		hasConnection && entry?.connectionState === "ACTIVE" && entry.noActionReason !== "NOT_ENABLED";
	const reconnectsWithToken =
		entry?.connectionState === "DISCONNECTED" &&
		entry.nextAction === "RECONNECT" &&
		!isManagedAtProvider;
	const cleanupConnectionId = entry?.connectionId;

	const metadata = useScmCredentialMetadata(workspaceSlug, entry);

	const sync = useConnectionSync({
		onSyncEnded: refreshAfterSync(queryClient, workspaceSlug, workspace.refresh),
		workspaceSlug,
		connectionId,
		isConnectionActive,
		nextAction: entry?.nextAction,
		connectionReads: [workspaceQuery, catalogQuery],
		entry,
		cancelsAfter: "step",
		onJobReceived,
	});

	// Whether the setup summary still has an open step follows the connection and its repositories.
	const setupQueryKey = workspaceSetup(workspaceSlug).queryKey;

	const gitHubRepositories = useConnectionRepositories({
		workspaceSlug,
		connectionId,
		kind,
		active: isConnectionActive,
		syncing: sync.hasActiveJob,
		onChanged: () => {
			void queryClient.invalidateQueries({ queryKey: setupQueryKey });
			sync.invalidateSyncActivity();
		},
	});

	const gitLabProjects = useConnectionProjects({
		workspaceSlug,
		connectionId,
		kind,
		active: isConnectionActive,
		syncing: sync.hasActiveJob,
		onChanged: () => {
			void queryClient.invalidateQueries({ queryKey: setupQueryKey });
			sync.invalidateSyncActivity();
		},
	});

	// A new token or connection can read other repositories or projects.
	const invalidateRepositorySet = () => {
		const path = { workspaceSlug, connectionId: connectionId ?? -1 };
		void queryClient.invalidateQueries({ queryKey: connectionProjectsKey(path) });
		void queryClient.invalidateQueries({ queryKey: connectionRepositoriesKey(path) });
		void queryClient.invalidateQueries({ queryKey: setupQueryKey });
		sync.invalidateSyncActivity();
	};

	const invalidateConnection = async () =>
		Promise.all([
			workspace.refresh(),
			queryClient.invalidateQueries({
				queryKey: catalogQueryOptions.queryKey,
				predicate: (query) => !readRefused(query.state),
			}),
			queryClient.invalidateQueries({
				queryKey: metadata.queryKey,
				predicate: (query) => !readRefused(query.state),
			}),
			queryClient.invalidateQueries({ queryKey: setupQueryKey }),
		]);

	const replaceToken = useMutation({
		...replaceCredential,
		onSuccess: async () => {
			// A first read that is still open can answer about the old token, and a refetch would join it.
			await Promise.all([
				queryClient.cancelQueries({ queryKey: catalogQueryOptions.queryKey }),
				queryClient.cancelQueries({ queryKey: metadata.queryKey }),
			]);
			await invalidateConnection();
			sync.invalidateSyncActivity();
			toast.success("Token replaced");
		},
	});
	const reconnectWithToken = useMutation({
		...connectWithCredential,
		onSuccess: async () => {
			await invalidateConnection();
			invalidateRepositorySet();
			toast.success(`${entry?.displayName ?? "Connection"} reconnected`);
		},
	});
	const tokenWrite = reconnectsWithToken ? reconnectWithToken : replaceToken;

	const disconnectProps = useScmDisconnect(workspaceSlug, entry, async () => {
		await invalidateConnection();
		invalidateRepositorySet();
	});

	const handleReplaceToken = async (accessToken: string) => {
		try {
			if (kind !== undefined && reconnectsWithToken && entry.connectionId !== undefined) {
				await reconnectWithToken.mutateAsync({
					path: { workspaceSlug },
					body: { kind, accessToken, connectionId: entry.connectionId },
				});
				reconnectWithToken.reset();
			} else {
				if (connectionId == null || !isConnectionActive || isManagedAtProvider) {
					return false;
				}
				await replaceToken.mutateAsync({
					path: { workspaceSlug, connectionId },
					body: { token: accessToken },
				});
				replaceToken.reset();
			}
			return true;
		} catch {
			return false;
		}
	};

	return {
		entry,
		scope,
		reviewSetup:
			workspaceData &&
			scm &&
			connectionId !== undefined &&
			(gitHubRepositories.enabled || gitLabProjects.enabled)
				? ({
						workspaceSlug,
						connectionId,
						source: scm.name,
						reviewsEnabled: workspaceData.practicesEnabled,
						reading: reviewReading(
							gitHubRepositories.enabled ? gitHubRepositories : gitLabProjects,
						),
					} as const)
				: undefined,
		peopleSetup:
			scm && connectionId !== undefined && isConnectionActive
				? { workspaceSlug, connectionId, tool: scm, onChanged: sync.invalidateSyncActivity }
				: undefined,
		selectionMissing: catalogQuery.isSuccess && selected === undefined,
		cleanupConnectionId,
		connectionId,
		kind,
		isManagedAtProvider,
		installationUrl: isConnectionActive ? installationUrl(entry) : undefined,
		hasConnection,
		isConnectionActive,
		reconnectsWithToken,
		isErasing: entry?.noActionReason === "ERASING",
		problem: metadata.problem,
		gitLabProjects: gitLabProjects.enabled ? gitLabProjects : undefined,
		gitHubRepositories: gitHubRepositories.enabled ? gitHubRepositories : undefined,
		disconnectProps,
		gitHubReconnectProps: useGitHubReconnect(workspaceSlug, entry),
		syncStatusHeaderProps: sync.syncStatusHeaderProps,
		jobHistoryProps: sync.jobHistoryProps,
		tokenWrite: { error: tokenWrite.error, reset: tokenWrite.reset },
		tokenSettingsProps: {
			entry,
			...metadata.token,
			pending: tokenWrite.isPending,
			error: tokenWrite.error,
			onSave: handleReplaceToken,
		} satisfies ComponentProps<typeof WorkspaceRepositoryTokenSettings>,
	};
}

/** The Disconnect of an active connection. */
function useScmDisconnect(
	workspaceSlug: string,
	entry: IntegrationCatalogEntry | undefined,
	readAgain: () => Promise<void>,
): Omit<WorkspaceConnectionDisconnectProps, "focusAfterId"> | undefined {
	const label = entry?.displayName ?? "connection";
	const disconnect = useMutation({
		...endConnection,
		onSuccess: () => {
			toast.success(`${label} disconnected`);
		},
		onError: (e) => {
			toast.error(`Couldn’t disconnect ${label}`, { description: problemDetailOf(e) });
		},
		// After an error too: the connection can have changed or ended, and a second try needs its current version.
		// The button waits for the read, so the next confirm uses its answer.
		onSettled: readAgain,
	});
	const target = entry?.connectionState === "ACTIVE" ? disconnectTargetOf(entry) : undefined;
	if (!target || !entry || !scmSettings(entry.kind) || entry.noActionReason === "NOT_ENABLED") {
		return undefined;
	}
	return {
		kind: entry.kind,
		managedAtProvider: entry.managedAtProvider,
		target,
		disconnectEffects: entry.disconnectEffects,
		onDisconnect: ({ connectionId: id, etag }) => {
			disconnect.mutate({ path: { workspaceSlug, id }, headers: { "If-Match": etag } });
		},
		pending: disconnect.isPending,
	};
}
