import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import type { ComponentProps } from "react";
import { syncPollInterval } from "@/areas/connections/lib/sync-poll";
import { toast } from "@/lib/toast";
import { retainedRead } from "@/runtime/tanstack-query/retained-read";

import {
	addRepositoryToMonitorMutation,
	createConnectionMutation,
	disconnectConnectionMutation,
	getGitLabRepositorySelectionOptions,
	getGitLabRepositorySelectionQueryKey,
	getIntegrationCatalogOptions,
	getRepositoriesToMonitorOptions,
	getStoppedGitLabProjectsOptions,
	getWorkspaceOptions,
	getWorkspaceSetupQueryKey,
	listConnectionRepositoriesQueryKey,
	listWorkspacesQueryKey,
	removeRepositoryToMonitorMutation,
	removeStoppedGitLabProjectMutation,
	readOptions,
	replaceConnectionTokenMutation,
	updateGitLabRepositorySelectionMutation,
} from "@/api/@tanstack/react-query.gen";
import type {
	GitLabRepositorySelection,
	GitLabStoppedProject,
	IntegrationCatalogEntry,
} from "@/api/types.gen";
import type { WorkspaceGitHubReconnect } from "@/areas/connections/admin/integrations/WorkspaceGitHubReconnect";
import type { WorkspaceGitLabProjectSelection } from "@/areas/connections/admin/integrations/WorkspaceGitLabProjectSelection";
import type { WorkspaceRepositoriesSettings } from "@/areas/connections/admin/integrations/WorkspaceRepositoriesSettings";
import type { WorkspaceRepositoryDisconnect } from "@/areas/connections/admin/integrations/WorkspaceRepositoryDisconnect";
import type { WorkspaceRepositoryTokenSettings } from "@/areas/connections/admin/integrations/WorkspaceRepositoryTokenSettings";
import type { WorkspaceStoppedGitLabProjects } from "@/areas/connections/admin/integrations/WorkspaceStoppedGitLabProjects";
import { SCM_CLASS_KEYS } from "@/areas/connections/admin/integrations/WorkspaceSyncResourcesTable";
import { useConnectionRepositories } from "@/areas/connections/hooks/use-connection-repositories";
import {
	type ConnectionSyncOptions,
	useConnectionSync,
} from "@/areas/connections/hooks/use-connection-sync";
import { disconnectTargetOf } from "@/areas/connections/lib/disconnect-target";
import { liveConnectionId, selectedConnection } from "@/areas/connections/lib/live-connection";
import {
	connectionScope,
	scmSettings,
	scmDisconnectTool,
	installationUrl,
} from "@/areas/connections/lib/settings";
import { problemIsRetryable, isProblemType, problemDetailOf } from "@/lib/problem-detail";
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
	const label = entry?.displayName ?? "Source control";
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
		expectedClassKeys: SCM_CLASS_KEYS,
		// A GitHub connection lists its own repositories, each with its state.
		readsResources: kind !== "GITHUB",
		cancelsAfter: "step",
		onJobReceived,
	});

	// Only an active GitLab connection has a project choice or stopped projects; the server refuses
	// both reads for any other, and removes stopped work only while the connection is active.
	const followsGitLabGroup = kind === "GITLAB" && isConnectionActive;
	const monitorsRepositories = followsGitLabGroup && !isManagedAtProvider;
	const monitoring = { path: { workspaceSlug }, query: { connectionId: connectionId ?? -1 } };
	const repositoriesQueryOptions = getRepositoriesToMonitorOptions(monitoring);
	const repositoriesQuery = useQuery({
		...repositoriesQueryOptions,
		enabled: monitorsRepositories,
		refetchInterval: syncPollInterval(sync.hasActiveJob),
	});
	useQueryReadRefusal(
		repositoriesQueryOptions.queryKey,
		repositoriesQuery.isError,
		repositoriesQuery.error,
	);
	// A failed refresh that can be retried keeps the rows, and a Stop open on one, beside the failure.
	// A refusal, or a read that never succeeded, shows none.
	const repositories = retainedRead(repositoriesQuery);

	const stoppedQueryOptions = getStoppedGitLabProjectsOptions(monitoring);
	const stoppedQuery = useQuery({
		...stoppedQueryOptions,
		enabled: followsGitLabGroup,
		refetchInterval: syncPollInterval(sync.hasActiveJob),
	});
	useQueryReadRefusal(stoppedQueryOptions.queryKey, stoppedQuery.isError, stoppedQuery.error);
	const stopped = retainedRead(stoppedQuery);

	// Whether Get started still asks an admin to set up the workspace follows the connection and its repositories.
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

	// A Stop, an Add and a removal each move a project between the two lists.
	const invalidateRepositorySet = () => {
		void queryClient.invalidateQueries({ queryKey: repositoriesQueryOptions.queryKey });
		void queryClient.invalidateQueries({ queryKey: stoppedQueryOptions.queryKey });
		void queryClient.invalidateQueries({
			queryKey: listConnectionRepositoriesQueryKey({
				path: { workspaceSlug, connectionId: connectionId ?? -1 },
			}),
		});
		void queryClient.invalidateQueries({ queryKey: setupQueryKey });
		sync.invalidateSyncActivity();
	};

	// A different mutation key detaches the observer and leaves callbacks with the original account.
	const addRepository = useMutation({
		...addRepositoryToMonitorMutation(),
		mutationKey: repositoriesQueryOptions.queryKey,
		onSuccess: invalidateRepositorySet,
		onError: (e) => {
			toast.error(`Couldn’t add the ${scope.one}`, { description: problemDetailOf(e) });
		},
	});
	const removeRepository = useMutation({
		...removeRepositoryToMonitorMutation(),
		mutationKey: repositoriesQueryOptions.queryKey,
		onSuccess: invalidateRepositorySet,
		onError: (e) => {
			if (isProblemType(e, "journal-pending")) {
				invalidateRepositorySet();
				toast.info("Monitoring stopped. The recovery copy is pending.");
				return;
			}
			toast.error(`Couldn’t stop monitoring the ${scope.one}`, {
				description: problemDetailOf(e),
			});
		},
	});

	// A refused or stale removal is answered by a fresh read, never sent again on its own. A newer Stop
	// read then replaces the row and its open confirmation, so the reason also stays in a toast.
	const removeStoppedProject = useMutation({
		...removeStoppedGitLabProjectMutation(),
		mutationKey: stoppedQueryOptions.queryKey,
		onError: (e) => {
			toast.error("Couldn’t remove the synced work", { description: problemDetailOf(e) });
		},
		onSettled: invalidateRepositorySet,
	});

	const selectionQueryOptions = getGitLabRepositorySelectionOptions(monitoring);
	const selectionQuery = useQuery({ ...selectionQueryOptions, enabled: followsGitLabGroup });
	useQueryReadRefusal(selectionQueryOptions.queryKey, selectionQuery.isError, selectionQuery.error);
	const selection = retainedRead(selectionQuery);

	const changeSelection = useMutation({
		...updateGitLabRepositorySelectionMutation(),
		mutationKey: selectionQueryOptions.queryKey,
		// The answer is the stored choice; reading it again afterwards catches a change made meanwhile.
		onSuccess: (stored, { path, query }) => {
			queryClient.setQueryData(getGitLabRepositorySelectionQueryKey({ path, query }), stored);
		},
		onSettled: async (_stored, _error, { path, query }) => {
			await queryClient.invalidateQueries({
				queryKey: getGitLabRepositorySelectionQueryKey({ path, query }),
			});
		},
	});

	// Mutation observers reset after render. The first render of another account must already be idle.
	const isCurrent = (target: typeof monitoring | undefined) =>
		target?.path.workspaceSlug === workspaceSlug && target.query.connectionId === connectionId;
	const writeState = (mutation: {
		status: string;
		error: unknown;
		variables?: typeof monitoring;
	}): ComponentProps<typeof WorkspaceGitLabProjectSelection>["saveState"] => {
		if (!isCurrent(mutation.variables)) {
			return { status: "idle" };
		}
		return mutation.status === "error"
			? { status: "error", error: mutation.error }
			: { status: mutation.status === "pending" ? "pending" : "idle" };
	};
	const saveState = writeState(changeSelection);

	const handleSelectionChange = async (
		repositorySelection: GitLabRepositorySelection["repositorySelection"],
	) => {
		if (
			!followsGitLabGroup ||
			selection.state.status !== "ready" ||
			saveState.status === "pending"
		) {
			return false;
		}
		try {
			await changeSelection.mutateAsync({ ...monitoring, body: { repositorySelection } });
			return true;
		} catch {
			return false;
		}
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
			toast.success(`${label} reconnected`);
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
		selectionMissing: catalogQuery.isSuccess && selected === undefined,
		cleanupConnectionId,
		connectionId,
		kind,
		label,
		isManagedAtProvider,
		installationUrl: isConnectionActive ? installationUrl(entry) : undefined,
		hasConnection,
		isConnectionActive,
		reconnectsWithToken,
		isErasing: entry?.noActionReason === "ERASING",
		problem: metadata.problem,
		followsGitLabGroup,
		monitorsRepositories,
		gitHubRepositories: gitHubRepositories.enabled ? gitHubRepositories : undefined,
		disconnectProps,
		gitHubReconnectProps: useGitHubReconnect(workspaceSlug, entry),
		connectionStored:
			catalogQuery.isSuccess && catalogQuery.isFetchedAfterMount
				? selected?.kind === "GITHUB" && selected.connectionState === "ACTIVE"
				: undefined,
		projectSelectionProps: {
			selection: selection.data?.repositorySelection,
			state: selection.state,
			saveState,
			onSelectionChange: handleSelectionChange,
		} satisfies ComponentProps<typeof WorkspaceGitLabProjectSelection>,
		syncStatusHeaderProps: sync.syncStatusHeaderProps,
		syncResourcesProps: sync.syncResourcesProps,
		jobHistoryProps: sync.jobHistoryProps,
		tokenWrite: { error: tokenWrite.error, reset: tokenWrite.reset },
		tokenSettingsProps: {
			entry,
			...metadata.token,
			pending: tokenWrite.isPending,
			error: tokenWrite.error,
			onSave: handleReplaceToken,
		} satisfies ComponentProps<typeof WorkspaceRepositoryTokenSettings>,
		repositoriesSettingsProps: {
			repositories: (repositories.data ?? []).map((repo) => ({
				nameWithOwner: repo,
			})),
			entry,
			state: repositories.state,
			addState: writeState(addRepository),
			removingRepository:
				removeRepository.isPending && isCurrent(removeRepository.variables)
					? removeRepository.variables.query.nameWithOwner
					: undefined,
			onAddRepository: async (nameWithOwner: string) => {
				if (!monitorsRepositories || repositories.state.status !== "ready") {
					return false;
				}
				try {
					await addRepository.mutateAsync({
						path: monitoring.path,
						query: { ...monitoring.query, nameWithOwner },
					});
					return true;
				} catch {
					return false;
				}
			},
			onRemoveRepository: (nameWithOwner: string) => {
				if (!monitorsRepositories || repositories.data?.includes(nameWithOwner) !== true) {
					return;
				}
				removeRepository.mutate({
					path: monitoring.path,
					query: { ...monitoring.query, nameWithOwner },
				});
			},
		} satisfies ComponentProps<typeof WorkspaceRepositoriesSettings>,
		stoppedProjectsProps: {
			projects: stopped.data ?? [],
			state: stopped.state,
			onRemove: async ({ repositoryItemId, stopReceipt }: GitLabStoppedProject) => {
				if (
					!followsGitLabGroup ||
					stopped.data?.some(
						(project) =>
							project.repositoryItemId === repositoryItemId && project.stopReceipt === stopReceipt,
					) !== true
				) {
					throw new Error("The stopped project is no longer listed.");
				}
				await removeStoppedProject.mutateAsync({
					path: { workspaceSlug, repositoryItemId },
					query: { ...monitoring.query, stopReceipt },
				});
			},
		} satisfies ComponentProps<typeof WorkspaceStoppedGitLabProjects>,
	};
}

/** The Disconnect of an active connection. */
function useScmDisconnect(
	workspaceSlug: string,
	entry: IntegrationCatalogEntry | undefined,
	readAgain: () => Promise<void>,
): ComponentProps<typeof WorkspaceRepositoryDisconnect> | undefined {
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
