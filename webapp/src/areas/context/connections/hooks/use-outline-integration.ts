import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useRef } from "react";
import { syncPollInterval } from "@/areas/context/connections/lib/sync-poll";
import { queryLoadState, readRetry } from "@/lib/panel-state";
import { toast } from "@/lib/toast";
import { retainedRead } from "@/runtime/tanstack-query/retained-read";

import {
	disconnectConnectionMutation,
	getIntegrationCatalogOptions,
	checkConnectionOptions,
	listConnectionCollectionsQueryKey,
	listConnectionsOptions,
	replaceConnectionTokenMutation,
} from "@/api/@tanstack/react-query.gen";
import { createConnection, type Options } from "@/api/sdk.gen";
import type { IntegrationCatalogEntry, CreateConnectionData } from "@/api/types.gen";
import type { OutlineConnectInput } from "@/areas/context/connections/admin/integrations/WorkspaceOutlineAccess";
import { useConnectionCollections } from "@/areas/context/connections/hooks/use-connection-collections";
import { useConnectionSync } from "@/areas/context/connections/hooks/use-connection-sync";
import type { DisconnectTarget } from "@/areas/context/connections/lib/disconnect-target";
import {
	selectedConnection,
	liveConnectionId,
} from "@/areas/context/connections/lib/live-connection";
import { problemDetailOf, stepUpChallengeOf } from "@/lib/problem-detail";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

const API_KEY_STATUS_STALE_MS = 5 * 60_000;

function outlineEntry(
	catalog: readonly IntegrationCatalogEntry[] | undefined,
	selectedId: number | undefined,
) {
	// Without an ID the page adds a connection: the offer beside the connections, or else the one row.
	const offer =
		selectedId === undefined
			? catalog?.find((entry) => entry.kind === "OUTLINE" && entry.connectionId === undefined)
			: undefined;
	return offer ?? selectedConnection(catalog, selectedId, (entry) => entry.kind === "OUTLINE");
}
function allowsOutline(entry: IntegrationCatalogEntry) {
	return entry.noActionReason !== "NOT_ENABLED" && entry.noActionReason !== "APP_UNAVAILABLE";
}

export function useOutlineIntegration(
	workspaceSlug: string,
	{
		connectionId: selectedId,
		onConnected,
		onSyncEnded,
	}: {
		connectionId?: number;
		onConnected?: (connectionId: number) => void;
		onSyncEnded: () => Promise<void>;
	},
) {
	const queryClient = useQueryClient();

	const connectionsQueryOptions = listConnectionsOptions({ path: { workspaceSlug } });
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
	const catalogEntry = outlineEntry(catalog, selectedId);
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
		allowsOutline(catalogEntry);
	const connectionId = outlineConnection?.id;

	// A catalog that never answered leaves the page with nothing to offer. An older answer still stands.
	const failedRead = catalogQuery.isError && !catalog ? catalogQuery : connectionsQuery;

	const apiKeyStatusQueryOptions = checkConnectionOptions({
		path: { workspaceSlug, connectionId: connectionId ?? -1 },
	});

	const sync = useConnectionSync({
		onSyncEnded,
		workspaceSlug,
		connectionId,
		isConnectionActive,
		nextAction: catalogEntry?.nextAction,
		connectionReads: [catalogQuery, connectionsQuery],
		entry: catalogEntry,
		// The page lists the collections itself, each with its state.
		// A run mirrors collections and is where a rejected token shows up, so both refresh with it.
		invalidateAlso: () => {
			void queryClient.invalidateQueries({
				queryKey: listConnectionCollectionsQueryKey({
					path: { workspaceSlug, connectionId: connectionId ?? -1 },
				}),
			});
			void queryClient.invalidateQueries({ queryKey: apiKeyStatusQueryOptions.queryKey });
		},
	});

	const collections = useConnectionCollections({
		workspaceSlug,
		connectionId,
		active: isConnectionActive,
		syncing: sync.hasActiveJob,
		onChanged: sync.invalidateSyncActivity,
	});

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
		// The status says whether the server made a connection or changed the key of one that it has.
		mutationFn: async (options: Options<CreateConnectionData>) => {
			const { data, response } = await createConnection({ ...options, throwOnError: true });
			return { connection: data.connection, created: response.status === 201 };
		},
		gcTime: 0,
		onSuccess: async ({ connection, created }) => {
			// An ended connection that is active again is a new connection for the reader.
			const known = connections?.find((row) => row.id === connection?.id);
			toast.success(
				!created && known && known.state !== "DISCONNECTED"
					? "This Outline workspace was already connected. It now uses the new key."
					: "Outline connected",
			);
			sync.invalidateSyncActivity();
			// The level of the new connection reads it from the list, so the list is read first.
			await invalidateConnections();
			if (connection) {
				onConnected?.(connection.id);
			}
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
		accessProps: {
			connection: outlineConnection,
			// The query keeps its last answer after a failed check, but only a check says the key works now.
			// A refusal that the server recorded is in the notice of the level already.
			apiKeyStatus:
				!isConnectionActive ||
				tokenQuery.isError ||
				(outlineConnection.problem ?? catalogEntry.problem)?.type === "CREDENTIAL_REFUSED"
					? undefined
					: tokenQuery.data,
			tokenState: isConnectionActive ? tokenState : undefined,
			checkConnection:
				tokenState.status === "error"
					? undefined
					: {
							pending: tokenQuery.isFetching,
							onCheck: () => {
								void tokenQuery.refetch({ cancelRefetch: false });
							},
						},
			connectPending: connect.isPending,
			disconnectPending: disconnect.isPending,
			connectFormRef,
			errorMessage: connectErrorMessage,
			nextAction: catalogEntry?.nextAction,
			noActionReason: catalogEntry?.noActionReason,
			onConnect: handleConnect,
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
		// Also while the app is unavailable: the way out is then the only step that is left.
		disconnectProps:
			isConnectionActive ||
			(outlineConnection?.state === "ACTIVE" && catalogEntry?.noActionReason === "APP_UNAVAILABLE")
				? {
						target: {
							connectionId: outlineConnection.id,
							reference: outlineConnection.reference,
							etag: outlineConnection.etag,
						},
						disconnectEffects: catalogEntry.disconnectEffects,
						onDisconnect: handleDisconnect,
						pending: disconnect.isPending,
					}
				: undefined,
		collections: isConnectionActive ? collections : undefined,
	};
}
