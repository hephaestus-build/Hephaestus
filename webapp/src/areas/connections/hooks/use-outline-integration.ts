import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useRef, useState } from "react";
import { syncPollInterval } from "@/areas/connections/lib/sync-poll";
import { isVisibleReference } from "@/lib/item-reference";
import { panelState, queryLoadState, readRetry } from "@/lib/panel-state";
import { toast } from "@/lib/toast";
import { retainedRead } from "@/runtime/tanstack-query/retained-read";

import {
	createConnectionMutation,
	deleteOutlineCollectionMutation,
	disconnectConnectionMutation,
	getIntegrationCatalogOptions,
	getConnectionTokenStateOptions,
	listOptions,
	listOutlineCollectionCandidatesOptions,
	listOutlineCollectionsOptions,
	registerOutlineCollectionMutation,
	replaceConnectionTokenMutation,
	updateOutlineCollectionStateMutation,
} from "@/api/@tanstack/react-query.gen";
import type { UpdateOutlineCollectionStateRequest } from "@/api/types.gen";
import type { OutlineConnectInput } from "@/areas/connections/admin/integrations/outline/OutlineConnectCard";
import { useConnectionSync } from "@/areas/connections/hooks/use-connection-sync";
import type { DisconnectTarget } from "@/areas/connections/lib/disconnect-target";
import { selectedConnection, liveConnectionId } from "@/areas/connections/lib/live-connection";
import { refText } from "@/integrations/items/sentence";
import { problemDetailOf, stepUpChallengeOf } from "@/lib/problem-detail";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

const API_KEY_STATUS_STALE_MS = 5 * 60_000;

export function useOutlineIntegration(
	workspaceSlug: string,
	{ connectionId: selectedId }: { connectionId?: number } = {},
) {
	const queryClient = useQueryClient();

	const connectionsQueryOptions = listOptions({ path: { workspaceSlug } });
	const connectionsQuery = useQuery({
		...connectionsQueryOptions,
		enabled: Boolean(workspaceSlug),
		refetchInterval: syncPollInterval(false),
	});
	useQueryReadRefusal(
		connectionsQueryOptions.queryKey,
		connectionsQuery.isError,
		connectionsQuery.error,
	);
	const connections = retainedRead(connectionsQuery).data;
	// The catalog says what an admin can do next with Outline; the sidebar reads the same key.
	const catalogQueryOptions = getIntegrationCatalogOptions({ path: { workspaceSlug } });
	const catalogQuery = useQuery({
		...catalogQueryOptions,
		enabled: Boolean(workspaceSlug),
	});
	useQueryReadRefusal(catalogQueryOptions.queryKey, catalogQuery.isError, catalogQuery.error);
	const catalog = retainedRead(catalogQuery).data;
	const catalogEntry = selectedConnection(catalog, selectedId, (entry) => entry.kind === "OUTLINE");
	const liveId = liveConnectionId(catalogEntry);

	const outlineConnection = connections?.find(
		(connection) =>
			connection.id === liveId &&
			connection.kind === "OUTLINE" &&
			connection.state !== "DISCONNECTED",
	);
	const hasConnection = outlineConnection != null;
	// The server refuses each action on Outline while the instance has it turned off.
	const isConnectionActive =
		outlineConnection?.state === "ACTIVE" &&
		catalogEntry?.connectionState === "ACTIVE" &&
		catalogEntry.noActionReason !== "NOT_ENABLED";
	const connectionId = outlineConnection?.id;

	// A catalog that never answered leaves the page with nothing to offer. An older answer still stands.
	const failedRead = catalogQuery.isError && !catalog ? catalogQuery : connectionsQuery;

	const collectionsQueryOptions = listOutlineCollectionsOptions({ path: { workspaceSlug } });
	const apiKeyStatusQueryOptions = getConnectionTokenStateOptions({
		path: { workspaceSlug, connectionId: connectionId ?? -1 },
	});

	const sync = useConnectionSync({
		workspaceSlug,
		connectionId,
		isConnectionActive,
		nextAction: catalogEntry?.nextAction,
		connectionReads: [catalogQuery, connectionsQuery],
		entry: catalogEntry,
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
		// A new collection waits as PENDING before the status read knows its sync. If a sync stops early,
		// its collections stay PENDING, and this reads quickly until the next one handles them.
		refetchInterval: ({ state }) =>
			syncPollInterval(
				sync.hasActiveJob ||
					(state.data?.some(
						(collection) => collection.state === "ENABLED" && collection.syncStatus === "PENDING",
					) ??
						false),
			),
	});
	useQueryReadRefusal(
		collectionsQueryOptions.queryKey,
		collectionsQuery.isError,
		collectionsQuery.error,
	);
	const collections = retainedRead(collectionsQuery);

	const tokenQuery = useQuery({
		...apiKeyStatusQueryOptions,
		enabled: isConnectionActive,
		staleTime: API_KEY_STATUS_STALE_MS,
		refetchInterval: syncPollInterval(false),
		retry: false,
	});
	const tokenState = queryLoadState(tokenQuery);

	const invalidateConnections = async () =>
		Promise.all([
			queryClient.invalidateQueries({ queryKey: connectionsQueryOptions.queryKey }),
			// The catalog names what a disconnect of the connection erases.
			queryClient.invalidateQueries({ queryKey: catalogQueryOptions.queryKey }),
		]);

	const connectFormRef = useRef<HTMLFormElement>(null);
	const connect = useMutation({
		...createConnectionMutation(),
		gcTime: 0,
		onSuccess: () => {
			toast.success("Outline connected");
			void invalidateConnections();
			sync.invalidateSyncActivity();
		},
		onError: (e, variables) => {
			if (stepUpChallengeOf(e)) {
				return;
			}
			if (!connectFormRef.current || variables.path.workspaceSlug !== workspaceSlug) {
				toast.error("Couldn’t connect Outline", { description: problemDetailOf(e) });
			}
		},
	});

	const disconnect = useMutation({
		...disconnectConnectionMutation(),
		onSuccess: () => {
			toast.success("Outline disconnected");
		},
		onError: (e) => {
			toast.error("Couldn’t disconnect Outline", { description: problemDetailOf(e) });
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
			toast.success(
				isVisibleReference(collection.reference)
					? `Collection “${refText(collection.reference)}” added`
					: "Collection added",
			);
			sync.invalidateSyncActivity();
		},
		onError: (e) => {
			toast.error("Couldn’t add the collection", { description: problemDetailOf(e) });
		},
	});

	const updateCollectionState = useMutation({
		...updateOutlineCollectionStateMutation(),
		onSuccess: (collection) => {
			toast.success(collection.state === "PAUSED" ? "Collection paused" : "Collection resumed");
			sync.invalidateSyncActivity();
		},
		onError: (e) => {
			toast.error("Couldn’t update the collection", { description: problemDetailOf(e) });
		},
	});

	const removeCollection = useMutation({
		...deleteOutlineCollectionMutation(),
		onSuccess: () => {
			toast.success("Collection removed and its mirrored documents erased");
			sync.invalidateSyncActivity();
		},
		onError: (e) => {
			toast.error("Couldn’t remove the collection", { description: problemDetailOf(e) });
		},
	});

	const connectErrorMessage =
		connect.isError && connect.variables.path.workspaceSlug === workspaceSlug
			? problemDetailOf(connect.error)
			: undefined;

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
		entry: catalogEntry,
		selectionMissing: catalogQuery.isSuccess && catalogEntry === undefined,
		cleanupConnectionId: catalogEntry?.connectionId,
		hasConnection,
		isConnectionActive,
		problem: outlineConnection?.problem ?? catalogEntry?.problem,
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
			connection: outlineConnection,
			// The query keeps its last answer after a failed check, but only a check says the key works now.
			// A refusal that the server recorded is in the notice above the card already.
			apiKeyStatus:
				!isConnectionActive ||
				tokenQuery.isError ||
				(outlineConnection.problem ?? catalogEntry.problem)?.type === "CREDENTIAL_REFUSED"
					? undefined
					: tokenQuery.data,
			tokenState: isConnectionActive ? tokenState : undefined,
			connectPending: connect.isPending,
			disconnectPending: disconnect.isPending,
			connectFormRef,
			errorMessage: connectErrorMessage,
			nextAction: catalogEntry?.nextAction,
			noActionReason: catalogEntry?.noActionReason,
			onConnect: handleConnect,
			disconnectTarget: isConnectionActive
				? {
						connectionId: outlineConnection.id,
						reference: outlineConnection.reference,
						etag: outlineConnection.etag,
					}
				: undefined,
			disconnectEffects: catalogEntry?.disconnectEffects,
			onDisconnect: handleDisconnect,
			replaceTokenPending: replaceToken.isPending,
			replaceTokenError:
				replaceToken.error == null ? undefined : problemDetailOf(replaceToken.error),
			onReplaceToken: async (token: string) => {
				if (connectionId == null || !isConnectionActive) {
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
					collections: collections.data ?? [],
					state: collections.state,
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
		collectionCandidates: panelState(query, (items) => ({ status: "ready" as const, items })),
	};
}
