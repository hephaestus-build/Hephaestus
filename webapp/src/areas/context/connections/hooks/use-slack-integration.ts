import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { syncPollInterval } from "@/areas/context/connections/lib/sync-poll";
import { combineReadFailures, panelState, readInFlight } from "@/lib/panel-state";
import { toast } from "@/lib/toast";
import { retainedRead } from "@/runtime/tanstack-query/retained-read";

import {
	createConnectionMutation,
	disconnectConnectionMutation,
	checkConnectionOptions,
	getIntegrationCatalogOptions,
	listConnectionOptOutsOptions,
} from "@/api/@tanstack/react-query.gen";

import type { WorkspaceSlackConnectionSettingsProps } from "@/areas/context/connections/admin/integrations/WorkspaceSlackConnectionSettings";
import type { WorkspaceSlackExcludedSendersProps } from "@/areas/context/connections/admin/integrations/WorkspaceSlackExcludedSenders";
import { useConnectionChannels } from "@/areas/context/connections/hooks/use-connection-channels";
import { useConnectionSync } from "@/areas/context/connections/hooks/use-connection-sync";
import {
	type DisconnectTarget,
	disconnectTargetOf,
} from "@/areas/context/connections/lib/disconnect-target";
import {
	liveConnectionId,
	selectedConnection,
} from "@/areas/context/connections/lib/live-connection";
import { problemIsRetryable, problemDetailOf } from "@/lib/problem-detail";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export function useSlackIntegration(
	workspaceSlug: string,
	{
		connectionId: selectedId,
		onSyncEnded,
	}: { connectionId?: number; onSyncEnded: () => Promise<void> },
) {
	const queryClient = useQueryClient();

	const catalogQueryOptions = getIntegrationCatalogOptions({ path: { workspaceSlug } });
	const catalogQuery = useQuery(catalogQueryOptions);
	useQueryReadRefusal(catalogQueryOptions.queryKey, catalogQuery.isError, catalogQuery.error);
	// A failed refresh that can be retried keeps the connection this key last read, and what is open on
	// it, beside the failure. A refusal withdraws it at once, before its entry is evicted, so nothing
	// the connection owns stays actionable.
	const connectionRetained = catalogQuery.isRefetchError && problemIsRetryable(catalogQuery.error);
	const catalog = !catalogQuery.isError || connectionRetained ? catalogQuery.data : undefined;
	const entry = selectedConnection(catalog, selectedId, (e) => e.kind === "SLACK");
	const connectionId = liveConnectionId(entry);
	const hasConnection = connectionId !== undefined;
	// The server refuses each action on Slack while the instance has it turned off.
	const isConnectionActive =
		hasConnection &&
		entry?.connectionState === "ACTIVE" &&
		entry.credentialsStored &&
		entry.noActionReason !== "NOT_ENABLED" &&
		entry.noActionReason !== "APP_UNAVAILABLE";

	const { isLoading, error: loadError } = catalogQuery;
	const loadFailure = combineReadFailures([catalogQuery]);

	const sync = useConnectionSync({
		onSyncEnded,
		workspaceSlug,
		connectionId,
		isConnectionActive,
		nextAction: entry?.nextAction,
		connectionReads: [catalogQuery],
		entry,
		// The level lists the channels itself.
	});

	// Slack answers this from the token itself. A failed read claims nothing, also over an earlier answer.
	const tokenQuery = useQuery({
		...checkConnectionOptions({
			path: { workspaceSlug, connectionId: connectionId ?? -1 },
		}),
		enabled: isConnectionActive,
		refetchInterval: syncPollInterval(false),
	});

	const optOutsQueryOptions = listConnectionOptOutsOptions({
		path: { workspaceSlug, connectionId: connectionId ?? -1 },
	});
	const optOutsQuery = useQuery({
		...optOutsQueryOptions,
		enabled: isConnectionActive,
		refetchInterval: syncPollInterval(false),
	});
	useQueryReadRefusal(optOutsQueryOptions.queryKey, optOutsQuery.isError, optOutsQuery.error);
	const optOuts = retainedRead(optOutsQuery);

	const channels = useConnectionChannels({
		workspaceSlug,
		connectionId,
		active: isConnectionActive,
		syncing: sync.hasActiveJob,
		// A channel that joins or leaves the set changes what a sync reads.
		onChanged: sync.invalidateSyncActivity,
	});

	const connect = useMutation({
		...createConnectionMutation(),
		onSuccess: (result) => {
			if (result.nextAction?.type === "REDIRECT") {
				window.location.assign(result.nextAction.url);
				// The page is unloading.
				return;
			}
			throw new Error("The answer to connecting Slack has no page to open.");
		},
		onError: (e) => {
			toast.error("Couldn’t connect Slack", { description: problemDetailOf(e) });
		},
	});

	const disconnect = useMutation({
		...disconnectConnectionMutation(),
		onSuccess: () => {
			toast.success("Slack disconnected");
		},
		onError: (e) => {
			toast.error("Couldn’t disconnect Slack", { description: problemDetailOf(e) });
		},
		// After an error too: the connection can have changed or ended, and a second try needs its current version.
		// The button waits for the read, so the next confirm uses its answer.
		onSettled: async () => {
			await queryClient.invalidateQueries({ queryKey: catalogQueryOptions.queryKey });
		},
	});

	// The disconnect of a connection that Slack already removed makes the erasure of its data due now.
	const eraseRemoved = useMutation({
		...disconnectConnectionMutation(),
		onSuccess: () => {
			toast.success("Erasing the Slack data");
		},
		onError: (e) => {
			toast.error("Couldn’t erase the Slack data", { description: problemDetailOf(e) });
		},
		// As after a disconnect: the button waits for the read, so a second try sends the current version.
		onSettled: async () =>
			queryClient.invalidateQueries({ queryKey: catalogQueryOptions.queryKey }),
	});

	// Connecting and reconnecting are one OAuth start: the server refreshes this workspace's active
	// connection when Slack returns the team it already holds.
	const startSlackOAuth = () => {
		connect.mutate({ path: { workspaceSlug }, body: { kind: "SLACK" } });
	};

	const disconnectSlack = ({ connectionId: id, etag }: DisconnectTarget) => {
		disconnect.mutate({ path: { workspaceSlug, id }, headers: { "If-Match": etag } });
	};

	function removedErasure(): Extract<
		WorkspaceSlackConnectionSettingsProps,
		{ state: "disconnected" }
	>["erasure"] {
		if (entry?.eraseAfter === undefined) {
			return undefined;
		}
		return {
			eraseAfter: entry.eraseAfter,
			target: disconnectTargetOf(entry),
			effects: entry.disconnectEffects,
			onEraseNow: ({ connectionId: id, etag }) => {
				eraseRemoved.mutate({ path: { workspaceSlug, id }, headers: { "If-Match": etag } });
			},
			pending: eraseRemoved.isPending,
		};
	}

	function connectionSettings(): WorkspaceSlackConnectionSettingsProps {
		if (isConnectionActive || entry?.noActionReason === "APP_UNAVAILABLE") {
			return {
				state: "connected",
				appUnavailable: entry.noActionReason === "APP_UNAVAILABLE",
				problem: entry.problem,
				scopeCheck: panelState(tokenQuery, ({ accepted, missingPermissions }) => ({
					status: "ready" as const,
					accepted,
					missingScopes: missingPermissions ?? [],
					pending: readInFlight(tokenQuery),
					onRetry: () => {
						void tokenQuery.refetch({ cancelRefetch: false });
					},
				})),
				onReconnect: startSlackOAuth,
				reconnectPending: connect.isPending,
				disconnectTarget: disconnectTargetOf(entry),
				disconnectEffects: entry.disconnectEffects,
				onDisconnect: disconnectSlack,
				disconnectPending: disconnect.isPending,
			};
		}
		if (entry?.noActionReason === "ERASING") {
			return { state: "erasing" };
		}
		if (entry?.noActionReason === "NOT_ENABLED") {
			return { state: "not-enabled", eraseAfter: entry.eraseAfter };
		}
		// An exception to the server's next action: it names none that gives an active connection with no
		// stored token a new one. Only connecting again does.
		if (entry?.nextAction === "CONNECT" || entry?.connectionState === "ACTIVE") {
			return {
				state: "disconnected",
				onConnect: startSlackOAuth,
				pending: connect.isPending,
				erasure: removedErasure(),
			};
		}
		return { state: "no-action" };
	}

	return {
		entry,
		selectionMissing: catalogQuery.isSuccess && entry === undefined,
		cleanupConnectionId: entry?.connectionId,
		connectionId,
		hasConnection,
		// Only a read that this page made counts: an earlier one can predate the connect.
		connectionStored:
			catalogQuery.isSuccess && catalogQuery.isFetchedAfterMount
				? entry?.connectionState === "ACTIVE"
				: undefined,
		problem: entry?.problem,
		isLoading,
		loadError,
		connectionRetained,
		loadFailure,
		syncStatusHeaderProps: sync.syncStatusHeaderProps,
		jobHistoryProps: sync.jobHistoryProps,
		connectionSettingsProps: connectionSettings(),
		optOutsProps: isConnectionActive
			? ({
					optOuts: optOuts.data ?? [],
					state: optOuts.state,
				} satisfies WorkspaceSlackExcludedSendersProps)
			: undefined,
		channels,
	};
}
