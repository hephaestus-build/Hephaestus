import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import type { ComponentProps } from "react";
import { readRetry } from "@/components/common/panel-state";
import { toast } from "@/lib/toast";

import {
	addRepositoryToMonitorMutation,
	getGitLabRepositorySelectionOptions,
	getGitLabRepositorySelectionQueryKey,
	getIntegrationCatalogOptions,
	getMemberOnboardingQueryKey,
	getRepositoriesToMonitorOptions,
	getStoppedGitLabProjectsOptions,
	getWorkspaceOptions,
	initiateMutation,
	listWorkspacesQueryKey,
	removeRepositoryToMonitorMutation,
	removeStoppedGitLabProjectMutation,
	readOptions,
	updateConnectionStatusMutation,
	updateGitLabRepositorySelectionMutation,
	updateTokenMutation,
} from "@/api/@tanstack/react-query.gen";
import type {
	ConnectionDetail,
	GitLabRepositorySelection,
	GitLabStoppedProject,
	IntegrationCatalogEntry,
	Workspace,
} from "@/api/types.gen";
import type { WorkspaceGitLabDisconnect } from "@/areas/connections/admin/integrations/WorkspaceGitLabDisconnect";
import type { WorkspaceGitLabProjectSelection } from "@/areas/connections/admin/integrations/WorkspaceGitLabProjectSelection";
import type { WorkspaceRepositoriesSettings } from "@/areas/connections/admin/integrations/WorkspaceRepositoriesSettings";
import type { WorkspaceScmTokenSettings } from "@/areas/connections/admin/integrations/WorkspaceScmTokenSettings";
import type { WorkspaceStoppedGitLabProjects } from "@/areas/connections/admin/integrations/WorkspaceStoppedGitLabProjects";
import { SCM_CLASS_KEYS } from "@/areas/connections/admin/integrations/WorkspaceSyncResourcesTable";
import {
	type ConnectionSyncOptions,
	useConnectionSync,
} from "@/areas/connections/hooks/use-connection-sync";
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
	const disconnectedGitLab = catalog?.find(isDisconnectedGitLab);
	return scmProviderOf(
		workspace == null ? undefined : (workspace.kind ?? disconnectedGitLab?.kind),
	);
}

function isDisconnectedGitLab(entry: IntegrationCatalogEntry | undefined) {
	return entry?.kind === "GITLAB" && entry.connectionState === "UNINSTALLED";
}

function readRefused(state: { status: string; error: unknown } | undefined) {
	return state?.status === "error" && !queryErrorIsRetryable(state.error);
}

function sameTokenEvidence(current: ConnectionDetail, previous: ConnectionDetail) {
	return (
		current.attentionProblem === previous.attentionProblem &&
		current.credentialsUnreadableSince?.getTime() ===
			previous.credentialsUnreadableSince?.getTime() &&
		current.tokenExpiresAt?.getTime() === previous.tokenExpiresAt?.getTime() &&
		current.tokenExpiryCheckedAt?.getTime() === previous.tokenExpiryCheckedAt?.getTime()
	);
}

function afterTokenReplacement(problem: IntegrationCatalogEntry["attentionProblem"]) {
	return problem === "CREDENTIAL_REVOKED" || problem === "CREDENTIAL_EXPIRING"
		? undefined
		: problem;
}

function useScmCredentialMetadata(
	workspaceSlug: string,
	entry: IntegrationCatalogEntry | undefined,
) {
	const connectionQueryOptions = readOptions({
		path: { workspaceSlug, id: entry?.connectionId ?? -1 },
	});
	const readsGitLabDetail =
		entry?.kind === "GITLAB" && entry.connected && entry.connectionId != null;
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
	const attentionProblem =
		entry?.kind === "GITHUB" && entry.connected && !entry.appInstallation
			? entry.attentionProblem
			: gitLabDetail?.attentionProblem;

	return {
		queryKey: connectionQueryOptions.queryKey,
		webhookFailure: gitLabDetail?.webhookFailure,
		token: {
			tokenExpiresAt: gitLabDetail?.tokenExpiresAt,
			tokenExpiryCheckedAt: gitLabDetail?.tokenExpiryCheckedAt,
			attentionProblem,
			isLoadingTokenMetadata: connectionQuery.isLoading,
			tokenMetadataError: readsGitLabDetail ? connectionQuery.error : null,
		},
	};
}

export function useScmIntegration(
	workspaceSlug: string,
	onJobReceived?: ConnectionSyncOptions["onJobReceived"],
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
	const { kind, label } = workspaceScmProvider(workspaceData, catalog);
	const entry = catalog?.find((e) => e.kind === kind);
	const isAppInstallationWorkspace = entry?.appInstallation === true;
	const hasConnection = entry?.connected === true;
	const isConnectionActive = entry?.connectionState === "ACTIVE";
	const canReconnectGitLab = isDisconnectedGitLab(entry);
	const repairConnectionId = entry?.connectionId;
	const connectionId = hasConnection ? entry.connectionId : undefined;

	const metadata = useScmCredentialMetadata(workspaceSlug, entry);

	const sync = useConnectionSync({
		workspaceSlug,
		connectionId,
		isConnectionActive,
		credentialsUnreadableSince: entry?.credentialsUnreadableSince,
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
	const onboardingQueryKey = getMemberOnboardingQueryKey({ path: { workspaceSlug } });

	// A Stop, an Add and a removal each move a project between the two lists.
	const invalidateRepositorySet = () => {
		void queryClient.invalidateQueries({ queryKey: repositoriesQueryOptions.queryKey });
		void queryClient.invalidateQueries({ queryKey: stoppedQueryOptions.queryKey });
		void queryClient.invalidateQueries({ queryKey: onboardingQueryKey });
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
			queryClient.invalidateQueries({ queryKey: onboardingQueryKey }),
			// The list carries the workspace's provider, which names the missing part in Get started.
			queryClient.invalidateQueries({ queryKey: listWorkspacesQueryKey() }),
		]);

	const replaceToken = useMutation({
		...updateTokenMutation(),
		gcTime: 0,
		onMutate: () => ({
			entry,
			catalogKey: catalogQueryOptions.queryKey,
			detailKey: metadata.queryKey,
			detail: queryClient.getQueryData(metadata.queryKey),
		}),
		onSuccess: async (_stored, _variables, before) => {
			// A poll can return the same facts with fresh Date objects while the write is pending.
			// Only retire those facts. A refused read must stay refused until its data is evicted.
			const { entry: previous, catalogKey, detailKey, detail } = before;
			const catalogState = queryClient.getQueryState(catalogKey);
			const detailState = queryClient.getQueryState(detailKey);
			if (previous?.connectionId != null && !readRefused(catalogState)) {
				queryClient.setQueryData(catalogKey, (entries) =>
					entries?.map((row) =>
						row.kind === previous.kind &&
						row.connectionId === previous.connectionId &&
						row.connected &&
						!row.appInstallation &&
						sameTokenEvidence(row, previous)
							? {
									...row,
									credentialsUnreadableSince: undefined,
									attentionProblem: afterTokenReplacement(row.attentionProblem),
								}
							: row,
					),
				);
			}
			const current = detailState?.data;
			if (
				previous?.kind === "GITLAB" &&
				detail &&
				current &&
				!readRefused(catalogState) &&
				!readRefused(detailState) &&
				current.id === previous.connectionId &&
				current.kind === previous.kind &&
				sameTokenEvidence(current, detail)
			) {
				queryClient.setQueryData(detailKey, {
					...current,
					credentialsUnreadableSince: undefined,
					attentionProblem: afterTokenReplacement(current.attentionProblem),
					tokenExpiresAt: undefined,
					tokenExpiryCheckedAt: undefined,
				});
			}
			await invalidateConnection();
			sync.invalidateSyncActivity();
			toast.success("Personal access token replaced");
		},
	});
	const reconnectGitLab = useMutation({
		...initiateMutation(),
		gcTime: 0,
		onSuccess: async () => {
			await invalidateConnection();
			invalidateRepositorySet();
			toast.success("GitLab reconnected");
		},
	});
	const tokenWrite = canReconnectGitLab ? reconnectGitLab : replaceToken;

	const gitLabDisconnectProps = useGitLabDisconnect(workspaceSlug, entry, async () => {
		await invalidateConnection();
		invalidateRepositorySet();
	});

	const handleReplaceToken = async (personalAccessToken: string) => {
		try {
			if (canReconnectGitLab) {
				await reconnectGitLab.mutateAsync({
					path: { workspaceSlug },
					body: { kind: "GITLAB", userInput: { personalAccessToken } },
				});
				reconnectGitLab.reset();
			} else {
				await replaceToken.mutateAsync({ path: { workspaceSlug }, body: { personalAccessToken } });
				replaceToken.reset();
			}
			return true;
		} catch {
			return false;
		}
	};

	return {
		repairConnectionId,
		connectionId,
		kind,
		label,
		isAppInstallationWorkspace,
		hasConnection,
		isConnectionActive,
		canReconnectGitLab,
		connectionState: entry?.connectionState,
		credentialsUnreadableSince: entry?.credentialsUnreadableSince,
		followsGitLabGroup,
		gitLabDisconnectProps,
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
		webhookFailure: metadata.webhookFailure,
		tokenSettingsProps: {
			providerLabel: label,
			reconnect: canReconnectGitLab,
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

/**
 * The GitLab Disconnect, for an active connection only. A GitHub App workspace is its installation, and a GitHub
 * token connection has no reconnect, so neither offers one.
 */
function useGitLabDisconnect(
	workspaceSlug: string,
	entry: IntegrationCatalogEntry | undefined,
	onDisconnected: () => Promise<void>,
): ComponentProps<typeof WorkspaceGitLabDisconnect> | undefined {
	const disconnect = useMutation({
		...updateConnectionStatusMutation(),
		onSuccess: async () => {
			await onDisconnected();
			toast.success("GitLab disconnected");
		},
		onError: (e) => {
			toast.error("We could not disconnect GitLab", { description: problemDetailOf(e) });
		},
	});
	const activeGitLabConnectionId =
		entry?.kind === "GITLAB" && entry.connected && entry.connectionState === "ACTIVE"
			? entry.connectionId
			: undefined;
	if (activeGitLabConnectionId === undefined) {
		return undefined;
	}
	return {
		onDisconnect: async () => {
			await disconnect.mutateAsync({
				path: { workspaceSlug, id: activeGitLabConnectionId },
				body: { state: "UNINSTALLED" },
			});
		},
		isDisconnecting: disconnect.isPending,
	};
}
