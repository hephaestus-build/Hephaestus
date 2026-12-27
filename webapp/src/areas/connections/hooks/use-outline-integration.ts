import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { queryLoadState, readRetry } from "@/components/common/panel-state";
import { toast } from "@/lib/toast";

import {
	createConnectionMutation,
	deleteOutlineCollectionMutation,
	disconnectConnectionMutation,
	getIntegrationCatalogOptions,
	getOutlineApiKeyStatusOptions,
	listOptions,
	listOutlineCollectionCandidatesOptions,
	listOutlineCollectionsOptions,
	registerOutlineCollectionMutation,
	replaceConnectionTokenMutation,
	updateOutlineCollectionStateMutation,
} from "@/api/@tanstack/react-query.gen";
import type { UpdateOutlineCollectionStateRequest } from "@/api/types.gen";
import type { OutlineConnectInput } from "@/areas/connections/admin/integrations/outline/OutlineConnectCard";
import { syncPollInterval } from "@/areas/connections/admin/integrations/sync-format";
import { useConnectionSync } from "@/areas/connections/hooks/use-connection-sync";
import { useLivePushUnavailable } from "@/areas/connections/hooks/use-sync-liveness";
import type { DisconnectTarget } from "@/areas/connections/lib/disconnect-target";
import { erasingPollInterval } from "@/areas/connections/lib/erasing-poll";
import { queryErrorIsRetryable } from "@/components/common/QueryErrorAlert";
import { problemDetailOf, stepUpChallengeOf } from "@/lib/problem-detail";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

const API_KEY_STATUS_STALE_MS = 5 * 60_000;

export function useOutlineIntegration(workspaceSlug: string) {
	const queryClient = useQueryClient();
	const livePushUnavailable = useLivePushUnavailable();

	const connectionsQueryOptions = listOptions({ path: { workspaceSlug } });
	const connectionsQuery = useQuery({
		...connectionsQueryOptions,
		enabled: Boolean(workspaceSlug),
	});
	const connections = connectionsQuery.data;
	// The catalog says what an admin can do next with Outline; the sidebar reads the same key.
	const catalogQueryOptions = getIntegrationCatalogOptions({ path: { workspaceSlug } });
	const catalogQuery = useQuery({
		...catalogQueryOptions,
		enabled: Boolean(workspaceSlug),
		refetchInterval: erasingPollInterval,
	});
	useQueryReadRefusal(catalogQueryOptions.queryKey, catalogQuery.isError, catalogQuery.error);
	const catalogEntry = catalogQuery.data?.find((entry) => entry.kind === "OUTLINE");

	const outlineConnection = connections?.find(
		(connection) => connection.kind === "OUTLINE" && connection.state !== "DISCONNECTED",
	);
	const hasConnection = outlineConnection != null;
	// The server refuses each action on Outline while the instance has it turned off.
	const isConnectionActive =
		outlineConnection?.state === "ACTIVE" && catalogEntry?.noActionReason !== "NOT_ENABLED";
	const connectionId = outlineConnection?.id;

	// A catalog that never answered leaves the page with nothing to offer. An older answer still stands.
	const failedRead = catalogQuery.isLoadingError ? catalogQuery : connectionsQuery;

	const collectionsQueryOptions = listOutlineCollectionsOptions({ path: { workspaceSlug } });
	const apiKeyStatusQueryOptions = getOutlineApiKeyStatusOptions({ path: { workspaceSlug } });

	const sync = useConnectionSync({
		workspaceSlug,
		connectionId,
		isConnectionActive,
		nextAction: catalogEntry?.nextAction,
		isConnectionLoading: connectionsQuery.isLoading,
		connectionError: connectionsQuery.error,
		connectionReads: [connectionsQuery],
		resourceNoun: "collection",
		resourceNounPlural: "collections",
		expectedClassKeys: ["documents"],
		// A run mirrors collections and is where a rejected token shows up, so both refresh with it.
		invalidateAlso: () => {
			void queryClient.invalidateQueries({ queryKey: collectionsQueryOptions.queryKey });
			void queryClient.invalidateQueries({ queryKey: apiKeyStatusQueryOptions.queryKey });
		},
	});

	const collectionsQuery = useQuery({
		...collectionsQueryOptions,
		enabled: isConnectionActive,
		// A collection still PENDING is work in flight, so it drives the same adaptive cadence as
		// an active job rather than a third hand-tuned interval.
		refetchInterval: (query) =>
			syncPollInterval(
				query.state.data?.some((collection) => collection.syncStatus === "PENDING") ?? false,
				livePushUnavailable,
			),
	});
	useQueryReadRefusal(
		collectionsQueryOptions.queryKey,
		collectionsQuery.isError,
		collectionsQuery.error,
	);
	// A retryable failed refresh keeps the collections this key last read, with the failure beside
	// them. A refusal, or a read that never succeeded, shows none.
	const collectionsRetained =
		collectionsQuery.isRefetchError && queryErrorIsRetryable(collectionsQuery.error);
	const collectionsFailed = collectionsQuery.isError && !collectionsRetained;
	const retryCollections = readRetry(collectionsQuery);

	const tokenQuery = useQuery({
		...apiKeyStatusQueryOptions,
		enabled: isConnectionActive,
		staleTime: API_KEY_STATUS_STALE_MS,
		retry: false,
	});
	const tokenState = queryLoadState(tokenQuery);

	const invalidateConnections = async () =>
		Promise.all([
			queryClient.invalidateQueries({ queryKey: connectionsQueryOptions.queryKey }),
			// The catalog names what a disconnect of the connection erases.
			queryClient.invalidateQueries({ queryKey: catalogQueryOptions.queryKey }),
		]);

	const connect = useMutation({
		...createConnectionMutation(),
		gcTime: 0,
		onSuccess: () => {
			toast.success("Outline connected");
			void invalidateConnections();
			sync.invalidateSyncActivity();
		},
		onError: (e) => {
			if (stepUpChallengeOf(e)) {
				return;
			}
			toast.error("We could not connect Outline", { description: problemDetailOf(e) });
		},
	});

	const disconnect = useMutation({
		...disconnectConnectionMutation(),
		onSuccess: () => {
			toast.success("Outline disconnected");
		},
		onError: (e) => {
			toast.error("We could not disconnect Outline", { description: problemDetailOf(e) });
		},
		// After an error too: the connection can have changed or ended, and a second try needs its current version.
		// The button waits for the read, so the next confirm uses its answer.
		onSettled: async () => {
			sync.invalidateSyncActivity();
			await invalidateConnections();
		},
	});

	const replaceToken = useMutation({
		...replaceConnectionTokenMutation(),
		gcTime: 0,
		onSuccess: async () => {
			// A first read that is still open asks about the old key, and a refetch would join it.
			await queryClient.cancelQueries({ queryKey: apiKeyStatusQueryOptions.queryKey });
			void invalidateConnections();
			sync.invalidateSyncActivity();
			// The shown answer is about the old key, so the form stays busy until Outline answers about the new one.
			await queryClient.refetchQueries(
				{ queryKey: apiKeyStatusQueryOptions.queryKey },
				{ cancelRefetch: false },
			);
			toast.success("Outline API key replaced");
		},
	});

	const registerCollection = useMutation({
		...registerOutlineCollectionMutation(),
		onSuccess: (collection) => {
			toast.success(`Collection “${collection.name ?? collection.collectionId}” added`);
			sync.invalidateSyncActivity();
		},
		onError: (e) => {
			toast.error("We could not add the collection", { description: problemDetailOf(e) });
		},
	});

	const updateCollectionState = useMutation({
		...updateOutlineCollectionStateMutation(),
		onSuccess: (collection) => {
			toast.success(collection.state === "PAUSED" ? "Collection paused" : "Collection resumed");
			sync.invalidateSyncActivity();
		},
		onError: (e) => {
			toast.error("We could not update the collection", { description: problemDetailOf(e) });
		},
	});

	const removeCollection = useMutation({
		...deleteOutlineCollectionMutation(),
		onSuccess: () => {
			toast.success("Collection removed and its mirrored documents erased");
			sync.invalidateSyncActivity();
		},
		onError: (e) => {
			toast.error("We could not remove the collection", { description: problemDetailOf(e) });
		},
	});

	const connectErrorMessage = connect.error == null ? undefined : problemDetailOf(connect.error);

	const handleConnect = (input: OutlineConnectInput) => {
		connect.mutate({
			path: { workspaceSlug },
			body: { kind: "OUTLINE", serverUrl: input.serverUrl, apiKey: input.apiKey },
		});
	};

	const handleDisconnect = ({ connectionId: id, etag }: DisconnectTarget) => {
		disconnect.mutate({ path: { workspaceSlug, id }, headers: { "If-Match": etag } });
	};

	const handleRegisterCollection = async ({ collectionId }: { collectionId: string }) => {
		await registerCollection.mutateAsync({
			path: { workspaceSlug },
			body: { collectionId },
		});
	};

	const handleUpdateCollectionState = async ({
		collectionId,
		state,
	}: {
		collectionId: string;
		state: UpdateOutlineCollectionStateRequest["state"];
	}) => {
		await updateCollectionState.mutateAsync({
			path: { workspaceSlug, collectionId },
			body: { state },
		});
	};

	const handleRemoveCollection = async ({ collectionId }: { collectionId: string }) => {
		await removeCollection.mutateAsync({ path: { workspaceSlug, collectionId } });
	};

	const candidates = useCollectionCandidates(workspaceSlug, isConnectionActive);

	return {
		// Exposed also while the connection is not active: reading job history is safe, and an admin then
		// needs to see what the last run did. Sync controls stay gated (isConnectionActive).
		connectionId,
		cleanupConnectionId: catalogEntry?.connectionId,
		hasConnection,
		isConnectionActive,
		problem: outlineConnection?.problem,
		// Until the catalog answers, the page cannot tell what to offer.
		isLoading: connectionsQuery.isLoading || catalogQuery.isLoading,
		connectionsError: failedRead.error,
		connectionsRetry: readRetry(failedRead),
		tokenState,
		syncStatusHeaderProps: sync.syncStatusHeaderProps,
		// The per-collection observability ledger — the same shared table SCM and Slack mount. Shown
		// also while the connection is not active, so an admin can see how far each collection got.
		syncResourcesProps: sync.syncResourcesProps,
		jobHistoryProps: sync.jobHistoryProps,
		credentialWrite: hasConnection
			? { error: replaceToken.error, reset: replaceToken.reset, serverUrl: undefined }
			: {
					error: connect.error,
					reset: connect.reset,
					serverUrl:
						connect.variables?.body.kind === "OUTLINE"
							? connect.variables.body.serverUrl
							: undefined,
				},
		connectCardProps: {
			connected: hasConnection,
			connectionState: outlineConnection?.state,
			connectionLabel: outlineConnection?.displayName,
			// The query keeps its last answer after a failed check, but only a check says the key works now.
			// A refusal that the server recorded is in the notice above the card already.
			apiKeyStatus:
				tokenQuery.isError || outlineConnection?.problem?.type === "CREDENTIAL_REFUSED"
					? undefined
					: tokenQuery.data,
			tokenState: isConnectionActive ? tokenState : undefined,
			connectPending: connect.isPending,
			disconnectPending: disconnect.isPending,
			errorMessage: connectErrorMessage,
			nextAction: catalogEntry?.nextAction,
			noActionReason: catalogEntry?.noActionReason,
			onConnect: handleConnect,
			disconnectTarget: outlineConnection && {
				connectionId: outlineConnection.id,
				etag: outlineConnection.etag,
			},
			disconnectEffects: catalogEntry?.disconnectEffects,
			onDisconnect: handleDisconnect,
			replaceTokenPending: replaceToken.isPending,
			replaceTokenError:
				replaceToken.error == null ? undefined : problemDetailOf(replaceToken.error),
			onReplaceToken: async (token: string) => {
				if (connectionId == null) {
					return false;
				}
				try {
					await replaceToken.mutateAsync({
						path: { workspaceSlug, connectionId },
						body: { token },
					});
					return true;
				} catch {
					return false;
				}
			},
		},
		collectionsProps: isConnectionActive
			? {
					collections: collectionsFailed ? [] : (collectionsQuery.data ?? []),
					loading: collectionsQuery.isLoading,
					error: collectionsFailed ? collectionsQuery.error : undefined,
					...retryCollections,
					refreshFailure: collectionsRetained
						? {
								error: collectionsQuery.error,
								...retryCollections,
							}
						: undefined,
					onRegisterCollection: handleRegisterCollection,
					onUpdateCollectionState: handleUpdateCollectionState,
					onRemoveCollection: handleRemoveCollection,
					...candidates,
				}
			: undefined,
	};
}

/**
 * The Add collections dialog and the collections Outline lists for it. Each open reads the list
 * again, so a collection shared with the bot a moment ago appears. The dialog belongs to an active
 * connection: when the connection stops, it closes, and a later reconnect does not reopen it.
 */
function useCollectionCandidates(workspaceSlug: string, connectionActive: boolean) {
	const [addOpen, setAddOpen] = useState(false);
	if (addOpen && !connectionActive) {
		setAddOpen(false);
	}
	const query = useQuery({
		...listOutlineCollectionCandidatesOptions({ path: { workspaceSlug } }),
		enabled: addOpen && connectionActive,
		staleTime: 0,
		retry: false,
	});
	return {
		addOpen,
		onAddOpenChange: setAddOpen,
		collectionCandidates: {
			items: query.data,
			loading: query.isLoading,
			error: query.isError ? query.error : undefined,
			...readRetry(query),
		},
	};
}
