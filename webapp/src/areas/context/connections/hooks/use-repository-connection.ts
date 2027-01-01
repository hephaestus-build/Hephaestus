import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import type { ComponentProps } from "react";
import { toast } from "@/lib/toast";

import {
	createConnectionMutation,
	disconnectConnectionMutation,
	getIntegrationCatalogOptions,
	getWorkspaceOptions,
	getWorkspaceSetupQueryKey,
	listConnectionProjectsQueryKey,
	listConnectionRepositoriesQueryKey,
	listWorkspacesQueryKey,
	readOptions,
	replaceConnectionTokenMutation,
} from "@/api/@tanstack/react-query.gen";
import type { IntegrationCatalogEntry } from "@/api/types.gen";
import type { WorkspaceConnectionDisconnectProps } from "@/areas/context/connections/admin/integrations/WorkspaceConnectionDisconnect";
import type { WorkspaceGitHubReconnect } from "@/areas/context/connections/admin/integrations/WorkspaceGitHubReconnect";
import type { WorkspaceRepositoryTokenSettings } from "@/areas/context/connections/admin/integrations/WorkspaceRepositoryTokenSettings";
import { useConnectionProjects } from "@/areas/context/connections/hooks/use-connection-projects";
import { useConnectionRepositories } from "@/areas/context/connections/hooks/use-connection-repositories";
import {
	type ConnectionSyncOptions,
	useConnectionSync,
} from "@/areas/context/connections/hooks/use-connection-sync";
import { disconnectTargetOf } from "@/areas/context/connections/lib/disconnect-target";
import {
	liveConnectionId,
	selectedConnection,
} from "@/areas/context/connections/lib/live-connection";
import { reviewReading } from "@/areas/context/connections/lib/review-reading";
import {
	connectionScope,
	scmSettings,
	scmDisconnectTool,
	installationUrl,
} from "@/areas/context/connections/lib/settings";
import { problemIsRetryable, problemDetailOf } from "@/lib/problem-detail";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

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
	const connectionQueryOptions = readOptions({
		path: { workspaceSlug, id: entry?.connectionId ?? -1 },
	});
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

export function useRepositoryConnection(
	workspaceSlug: string,
	{
		onJobReceived,
		connectionId: selectedId,
	}: {
		connectionId?: number;
		onJobReceived?: ConnectionSyncOptions["onJobReceived"];
	} = {},
) {
	const queryClient = useQueryClient();

	const workspaceQueryOptions = getWorkspaceOptions({ path: { workspaceSlug } });
	const workspaceQuery = useQuery(workspaceQueryOptions);
	useQueryReadRefusal(workspaceQueryOptions.queryKey, workspaceQuery.isError, workspaceQuery.error);
	const workspaceData =
		!workspaceQuery.isError || refreshRetryable(workspaceQuery) ? workspaceQuery.data : undefined;

	const catalogQueryOptions = getIntegrationCatalogOptions({ path: { workspaceSlug } });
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
	const kind = scmSettings(entry?.kind)?.kind;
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
	const setupQueryKey = getWorkspaceSetupQueryKey({ path: { workspaceSlug } });

	const gitHubRepositories = useConnectionRepositories({
		workspaceSlug,
		connectionId,
		active: kind === "GITHUB" && isConnectionActive,
		syncing: sync.hasActiveJob,
		onChanged: () => {
			void queryClient.invalidateQueries({ queryKey: setupQueryKey });
			sync.invalidateSyncActivity();
		},
	});

	const gitLabProjects = useConnectionProjects({
		workspaceSlug,
		connectionId,
		active: kind === "GITLAB" && isConnectionActive,
		syncing: sync.hasActiveJob,
		onChanged: () => {
			void queryClient.invalidateQueries({ queryKey: setupQueryKey });
			sync.invalidateSyncActivity();
		},
	});

	// A new token or connection can read other repositories or projects.
	const invalidateRepositorySet = () => {
		const path = { workspaceSlug, connectionId: connectionId ?? -1 };
		void queryClient.invalidateQueries({ queryKey: listConnectionProjectsQueryKey({ path }) });
		void queryClient.invalidateQueries({ queryKey: listConnectionRepositoriesQueryKey({ path }) });
		void queryClient.invalidateQueries({ queryKey: setupQueryKey });
		sync.invalidateSyncActivity();
	};

	const invalidateConnection = async () =>
		Promise.all([
			queryClient.invalidateQueries({ queryKey: workspaceQueryOptions.queryKey }),
			queryClient.invalidateQueries({
				queryKey: catalogQueryOptions.queryKey,
				predicate: (query) => !readRefused(query.state),
			}),
			queryClient.invalidateQueries({
				queryKey: metadata.queryKey,
				predicate: (query) => !readRefused(query.state),
			}),
			queryClient.invalidateQueries({ queryKey: setupQueryKey }),
			// A change of connection can change this workspace’s sites.
			queryClient.invalidateQueries({ queryKey: listWorkspacesQueryKey() }),
		]);

	const replaceToken = useMutation({
		...replaceConnectionTokenMutation(),
		gcTime: 0,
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
		...createConnectionMutation(),
		gcTime: 0,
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
			connectionId !== undefined &&
			(gitHubRepositories.enabled || gitLabProjects.enabled)
				? ({
						workspaceSlug,
						connectionId,
						source: gitHubRepositories.enabled ? "GitHub" : "GitLab",
						reviewsEnabled: workspaceData.practicesEnabled,
						reading: reviewReading(
							gitHubRepositories.enabled ? gitHubRepositories : gitLabProjects,
						),
					} as const)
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
		connectionStored:
			catalogQuery.isSuccess && catalogQuery.isFetchedAfterMount
				? selected?.kind === "GITHUB" && selected.connectionState === "ACTIVE"
				: undefined,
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
	const tool = entry && scmDisconnectTool(entry);
	const label = entry?.displayName ?? "connection";
	const disconnect = useMutation({
		...disconnectConnectionMutation(),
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
	if (tool === undefined || !target || !entry || entry.noActionReason === "NOT_ENABLED") {
		return undefined;
	}
	return {
		tool,
		target,
		disconnectEffects: entry.disconnectEffects,
		onDisconnect: ({ connectionId: id, etag }) => {
			disconnect.mutate({ path: { workspaceSlug, id }, headers: { "If-Match": etag } });
		},
		pending: disconnect.isPending,
	};
}

/** The way back to a disconnected app installation. A token connection returns through the token form. */
function useGitHubReconnect(
	workspaceSlug: string,

	entry: IntegrationCatalogEntry | undefined,
): ComponentProps<typeof WorkspaceGitHubReconnect> | undefined {
	const install = useMutation({
		...createConnectionMutation(),
		onSuccess: (result) => {
			if (result.nextAction?.type !== "REDIRECT") {
				throw new Error("The answer to connecting GitHub has no page to open.");
			}
			window.location.assign(result.nextAction.url);
		},
		onError: (e) => {
			toast.error("Couldn’t reconnect GitHub", { description: problemDetailOf(e) });
		},
	});
	if (
		entry?.kind !== "GITHUB" ||
		!entry.managedAtProvider ||
		entry.connectionState !== "DISCONNECTED" ||
		entry.noActionReason === "ERASING"
	) {
		return undefined;
	}
	return {
		reference: entry.reference,
		onReconnect:
			entry.nextAction === "RECONNECT"
				? () => install.mutate({ path: { workspaceSlug }, body: { kind: "GITHUB" } })
				: undefined,
		pending: install.isPending,
	};
}
