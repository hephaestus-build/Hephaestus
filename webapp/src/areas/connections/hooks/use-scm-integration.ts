import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import type { ComponentProps } from "react";
import { readRetry } from "@/components/common/panel-state";
import { toast } from "@/lib/toast";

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
	Workspace,
} from "@/api/types.gen";
import type { WorkspaceGitHubReconnect } from "@/areas/connections/admin/integrations/WorkspaceGitHubReconnect";
import type { WorkspaceGitLabProjectSelection } from "@/areas/connections/admin/integrations/WorkspaceGitLabProjectSelection";
import type { WorkspaceRepositoriesSettings } from "@/areas/connections/admin/integrations/WorkspaceRepositoriesSettings";
import type { WorkspaceScmDisconnect } from "@/areas/connections/admin/integrations/WorkspaceScmDisconnect";
import type { WorkspaceScmTokenSettings } from "@/areas/connections/admin/integrations/WorkspaceScmTokenSettings";
import type { WorkspaceStoppedGitLabProjects } from "@/areas/connections/admin/integrations/WorkspaceStoppedGitLabProjects";
import { SCM_CLASS_KEYS } from "@/areas/connections/admin/integrations/WorkspaceSyncResourcesTable";
import {
	type ConnectionSyncOptions,
	useConnectionSync,
} from "@/areas/connections/hooks/use-connection-sync";
import { disconnectTargetOf } from "@/areas/connections/lib/disconnect-target";
import { erasingPollInterval } from "@/areas/connections/lib/erasing-poll";
import { liveConnectionId } from "@/areas/connections/lib/live-connection";
import { scmProviderOf } from "@/areas/connections/lib/scm-provider";
import { queryErrorIsRetryable } from "@/components/common/QueryErrorAlert";
import { isProblemType, problemDetailOf } from "@/lib/problem-detail";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** Whether a failed refresh can be retried, so the data this key last read still stands beside it. */
function refreshRetryable(query: { isRefetchError: boolean; error: unknown }) {
	return query.isRefetchError && queryErrorIsRetryable(query.error);
}

function workspaceScmProvider(
	workspace: Workspace | undefined,
	catalog: IntegrationCatalogEntry[] | undefined,
) {
	if (workspace === undefined || workspace.kind !== undefined) {
		return scmProviderOf(workspace?.kind);
	}
	// A disconnect takes the provider off the workspace. The page still belongs to the account that it had.
	const [last] = (catalog ?? [])
		.filter(
			(entry) =>
				entry.connectionState === "DISCONNECTED" && scmProviderOf(entry.kind).kind !== undefined,
		)
		.sort((a, b) => (b.connectionId ?? 0) - (a.connectionId ?? 0));
	return scmProviderOf(last?.kind);
}

/**
 * Whether the server stores a GitHub connection, or undefined until a read of this page says so: an earlier read can
 * predate the connect. The kind of the page waits for the workspace, so it does not name the entry here.
 */
function gitHubStored(catalog: {
	isFetchedAfterMount: boolean;
	isSuccess: boolean;
	data: IntegrationCatalogEntry[] | undefined;
}) {
	const entries = catalog.isSuccess && catalog.isFetchedAfterMount ? catalog.data : undefined;
	return entries?.some((e) => e.kind === "GITHUB" && e.connectionState === "ACTIVE");
}

function readRefused(state: { status: string; error: unknown } | undefined) {
	return state?.status === "error" && !queryErrorIsRetryable(state.error);
}

function useScmCredentialMetadata(
	workspaceSlug: string,
	entry: IntegrationCatalogEntry | undefined,
) {
	const connectionQueryOptions = readOptions({
		path: { workspaceSlug, id: entry?.connectionId ?? -1 },
	});
	const readsGitLabDetail = entry?.kind === "GITLAB" && liveConnectionId(entry) !== undefined;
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
		readsGitLabDetail && (!connectionQuery.isError || refreshRetryable(connectionQuery))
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

/** @param confirmsConnect the page opened with the answer to a connect, so it reads the connection again. */
export function useScmIntegration(
	workspaceSlug: string,
	{
		onJobReceived,
		confirmsConnect = false,
	}: { onJobReceived?: ConnectionSyncOptions["onJobReceived"]; confirmsConnect?: boolean } = {},
) {
	const queryClient = useQueryClient();

	const workspaceQueryOptions = getWorkspaceOptions({ path: { workspaceSlug } });
	const workspaceQuery = useQuery(workspaceQueryOptions);
	useQueryReadRefusal(workspaceQueryOptions.queryKey, workspaceQuery.isError, workspaceQuery.error);
	const workspaceData =
		!workspaceQuery.isError || refreshRetryable(workspaceQuery) ? workspaceQuery.data : undefined;

	const catalogQueryOptions = getIntegrationCatalogOptions({ path: { workspaceSlug } });
	const catalogQuery = useQuery({
		...catalogQueryOptions,
		refetchInterval: erasingPollInterval,
		// The menu reads this list too, and an answer that is still fresh would otherwise stop the read below.
		refetchOnMount: confirmsConnect ? "always" : true,
	});
	useQueryReadRefusal(catalogQueryOptions.queryKey, catalogQuery.isError, catalogQuery.error);
	// A refused lookup withdraws the connection it last read at once, before its entry is evicted, so
	// nothing the connection owns stays actionable. An outage keeps it, with the failure in the header.
	const catalog =
		!catalogQuery.isError || refreshRetryable(catalogQuery) ? catalogQuery.data : undefined;
	const { kind, label } = workspaceScmProvider(workspaceData, catalog);
	const entry = catalog?.find((e) => e.kind === kind);
	const isManagedAtProvider = entry?.managedAtProvider === true;
	const connectionId = liveConnectionId(entry);
	const hasConnection = connectionId !== undefined;
	const isConnectionActive = entry?.connectionState === "ACTIVE";
	const reconnectsWithToken = entry?.nextAction === "RECONNECT" && !isManagedAtProvider;
	const cleanupConnectionId = entry?.connectionId;

	const metadata = useScmCredentialMetadata(workspaceSlug, entry);

	const sync = useConnectionSync({
		workspaceSlug,
		connectionId,
		isConnectionActive,
		nextAction: entry?.nextAction,
		isConnectionLoading: workspaceQuery.isLoading || catalogQuery.isLoading,
		connectionError: workspaceQuery.error ?? catalogQuery.error,
		connectionReads: [workspaceQuery, catalogQuery],
		resourceNoun: "repository",
		resourceNounPlural: "repositories",
		expectedClassKeys: SCM_CLASS_KEYS,
		cancelsAfter: "step",
		onJobReceived,
	});

	const repositoriesQueryOptions = getRepositoriesToMonitorOptions({ path: { workspaceSlug } });
	const repositoriesQuery = useQuery(repositoriesQueryOptions);
	useQueryReadRefusal(
		repositoriesQueryOptions.queryKey,
		repositoriesQuery.isError,
		repositoriesQuery.error,
	);
	// A failed refresh that can be retried keeps the rows, and a Stop open on one, beside the failure.
	// A refusal, or a read that never succeeded, shows none.
	const repositoriesRetained = refreshRetryable(repositoriesQuery);
	const repositoriesFailed = repositoriesQuery.isError && !repositoriesRetained;
	const refetchRepositories = readRetry(repositoriesQuery);

	// Only an active GitLab connection has a project choice or stopped projects; the server refuses
	// both reads for any other, and removes stopped work only while the connection is active.
	const followsGitLabGroup = kind === "GITLAB" && isConnectionActive;

	const stoppedQueryOptions = getStoppedGitLabProjectsOptions({ path: { workspaceSlug } });
	const stoppedQuery = useQuery({ ...stoppedQueryOptions, enabled: followsGitLabGroup });
	useQueryReadRefusal(stoppedQueryOptions.queryKey, stoppedQuery.isError, stoppedQuery.error);
	const stoppedRetained = refreshRetryable(stoppedQuery);
	const stoppedFailed = stoppedQuery.isError && !stoppedRetained;

	// Whether Get started still asks an admin to set up the workspace follows the connection and its repositories.
	const setupQueryKey = getWorkspaceSetupQueryKey({ path: { workspaceSlug } });

	// A Stop, an Add and a removal each move a project between the two lists.
	const invalidateRepositorySet = () => {
		void queryClient.invalidateQueries({ queryKey: repositoriesQueryOptions.queryKey });
		void queryClient.invalidateQueries({ queryKey: stoppedQueryOptions.queryKey });
		void queryClient.invalidateQueries({ queryKey: setupQueryKey });
		sync.invalidateSyncActivity();
	};

	const addRepository = useMutation({
		...addRepositoryToMonitorMutation(),
		onSuccess: invalidateRepositorySet,
		onError: (e) => {
			toast.error("We could not add the repository", { description: problemDetailOf(e) });
		},
	});
	const removeRepository = useMutation({
		...removeRepositoryToMonitorMutation(),
		onSuccess: invalidateRepositorySet,
		onError: (e) => {
			if (isProblemType(e, "journal-pending")) {
				invalidateRepositorySet();
				toast.info("Monitoring stopped. The recovery copy is pending.");
				return;
			}
			toast.error("We could not stop monitoring the repository", {
				description: problemDetailOf(e),
			});
		},
	});

	// A refused or stale removal is answered by a fresh read, never sent again on its own. A newer Stop
	// read then replaces the row and its open confirmation, so the reason also stays in a toast.
	const removeStoppedProject = useMutation({
		...removeStoppedGitLabProjectMutation(),
		onError: (e) => {
			toast.error("We could not remove the synced work", { description: problemDetailOf(e) });
		},
		onSettled: invalidateRepositorySet,
	});

	const selectionQueryOptions = getGitLabRepositorySelectionOptions({ path: { workspaceSlug } });
	const selectionQuery = useQuery({ ...selectionQueryOptions, enabled: followsGitLabGroup });
	useQueryReadRefusal(selectionQueryOptions.queryKey, selectionQuery.isError, selectionQuery.error);
	const selectionRetained = refreshRetryable(selectionQuery);
	const selectionFailed = selectionQuery.isError && !selectionRetained;
	const selectionRetry = readRetry(selectionQuery);

	const changeSelection = useMutation({
		...updateGitLabRepositorySelectionMutation(),
		// The answer is the stored choice; reading it again afterwards catches a change made meanwhile.
		onSuccess: (stored, { path }) => {
			queryClient.setQueryData(getGitLabRepositorySelectionQueryKey({ path }), stored);
		},
		onSettled: async (_stored, _error, { path }) => {
			await queryClient.invalidateQueries({
				queryKey: getGitLabRepositorySelectionQueryKey({ path }),
			});
		},
	});

	const handleSelectionChange = async (
		repositorySelection: GitLabRepositorySelection["repositorySelection"],
	) => {
		if (changeSelection.isPending) {
			return false;
		}
		try {
			await changeSelection.mutateAsync({ path: { workspaceSlug }, body: { repositorySelection } });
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
			// The list carries the workspace's provider, which names the missing part in Get started.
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
			if (kind !== undefined && reconnectsWithToken) {
				await reconnectWithToken.mutateAsync({
					path: { workspaceSlug },
					body: { kind, accessToken },
				});
				reconnectWithToken.reset();
			} else {
				if (connectionId == null) {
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
		cleanupConnectionId,
		connectionId,
		kind,
		label,
		isManagedAtProvider,
		managesInstallation: isManagedAtProvider && kind === "GITHUB" && hasConnection,
		hasConnection,
		isConnectionActive,
		reconnectsWithToken,
		isErasing: entry?.noActionReason === "ERASING",
		problem: metadata.problem,
		followsGitLabGroup,
		disconnectProps,
		gitHubReconnectProps: useGitHubReconnect(workspaceSlug, workspaceData?.accountLogin, entry),
		connectionStored: gitHubStored(catalogQuery),
		projectSelectionProps: {
			selection: selectionFailed ? undefined : selectionQuery.data?.repositorySelection,
			loading: selectionQuery.isLoading,
			error: selectionFailed ? selectionQuery.error : null,
			refreshFailure: selectionRetained
				? {
						error: selectionQuery.error,
						...selectionRetry,
					}
				: undefined,
			onRetry: selectionRetry.onRetry,
			retryPending: selectionRetry.pending,
			pending: changeSelection.isPending,
			saveError: changeSelection.error,
			onSelectionChange: handleSelectionChange,
		} satisfies ComponentProps<typeof WorkspaceGitLabProjectSelection>,
		syncStatusHeaderProps: sync.syncStatusHeaderProps,
		syncHeaderRetry: sync.headerRetry,
		syncResourcesProps: sync.syncResourcesProps,
		jobHistoryProps: sync.jobHistoryProps,
		tokenWrite: { error: tokenWrite.error, reset: tokenWrite.reset },
		tokenSettingsProps: {
			providerLabel: label,
			reconnectAccount: reconnectsWithToken ? workspaceData?.accountLogin : undefined,
			...metadata.token,
			pending: tokenWrite.isPending,
			error: tokenWrite.error,
			onSave: handleReplaceToken,
		} satisfies ComponentProps<typeof WorkspaceScmTokenSettings>,
		repositoriesSettingsProps: {
			repositories: (repositoriesFailed ? [] : (repositoriesQuery.data ?? [])).map((repo) => ({
				nameWithOwner: repo,
			})),
			provider: kind,
			providerLabel: label,
			loading: repositoriesQuery.isLoading,
			error: repositoriesFailed ? repositoriesQuery.error : null,
			refreshFailure: repositoriesRetained
				? {
						error: repositoriesQuery.error,
						...refetchRepositories,
					}
				: undefined,
			addRepositoryError: addRepository.error,
			isAddingRepository: addRepository.isPending,
			isRemovingRepository: removeRepository.isPending,
			onAddRepository: async (nameWithOwner: string) => {
				try {
					await addRepository.mutateAsync({ path: { workspaceSlug }, query: { nameWithOwner } });
					return true;
				} catch {
					return false;
				}
			},
			onRemoveRepository: (nameWithOwner: string) => {
				removeRepository.mutate({ path: { workspaceSlug }, query: { nameWithOwner } });
			},
			...refetchRepositories,
		} satisfies ComponentProps<typeof WorkspaceRepositoriesSettings>,
		stoppedProjectsProps: {
			projects: stoppedFailed ? [] : (stoppedQuery.data ?? []),
			loading: stoppedQuery.isLoading,
			error: stoppedFailed ? stoppedQuery.error : null,
			refreshFailure: stoppedRetained
				? {
						error: stoppedQuery.error,

						...readRetry(stoppedQuery),
					}
				: undefined,
			...readRetry(stoppedQuery),
			// The confirmation names one listed Stop; its root and receipt are sent as listed.
			onRemove: async ({ repositoryItemId, stopReceipt }: GitLabStoppedProject) => {
				await removeStoppedProject.mutateAsync({
					path: { workspaceSlug, repositoryItemId },
					query: { stopReceipt },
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
): ComponentProps<typeof WorkspaceScmDisconnect> | undefined {
	const { kind, label } = scmProviderOf(entry?.kind);
	const disconnect = useMutation({
		...disconnectConnectionMutation(),
		onSuccess: () => {
			toast.success(`${label} disconnected`);
		},
		onError: (e) => {
			toast.error(`We could not disconnect ${label}`, { description: problemDetailOf(e) });
		},
		// After an error too: the connection can have changed or ended, and a second try needs its current version.
		// The button waits for the read, so the next confirm uses its answer.
		onSettled: readAgain,
	});
	const target = entry?.connectionState === "ACTIVE" ? disconnectTargetOf(entry) : undefined;
	if (kind === undefined || !target) {
		return undefined;
	}
	const gitHubTool = entry?.managedAtProvider === true ? "GITHUB_APP" : "GITHUB_TOKEN";
	return {
		tool: kind === "GITLAB" ? "GITLAB" : gitHubTool,
		target,
		disconnectEffects: entry?.disconnectEffects,
		onDisconnect: ({ connectionId: id, etag }) => {
			disconnect.mutate({ path: { workspaceSlug, id }, headers: { "If-Match": etag } });
		},
		pending: disconnect.isPending,
	};
}

/** The way back to a disconnected app installation. A token connection returns through the token form. */
function useGitHubReconnect(
	workspaceSlug: string,
	account: string | undefined,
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
			toast.error("We could not reconnect GitHub", { description: problemDetailOf(e) });
		},
	});
	if (
		account === undefined ||
		entry?.kind !== "GITHUB" ||
		!entry.managedAtProvider ||
		entry.connectionState !== "DISCONNECTED" ||
		entry.noActionReason === "ERASING"
	) {
		return undefined;
	}
	return {
		account,
		onReconnect:
			entry.nextAction === "RECONNECT"
				? () => install.mutate({ path: { workspaceSlug }, body: { kind: "GITHUB" } })
				: undefined,
		pending: install.isPending,
	};
}
