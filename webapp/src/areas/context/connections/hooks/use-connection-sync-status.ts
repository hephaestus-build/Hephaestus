import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useEffectEvent, useRef } from "react";
import { syncPollInterval } from "@/areas/context/connections/lib/sync-poll";

import {
	listConnectionProjectsQueryKey,
	getConnectionSyncStatusOptions,
	getIntegrationCatalogQueryKey,
	checkConnectionQueryKey,
	listConnectionSyncJobsQueryKey,
	listFailedEventsQueryKey,
	listAvailableConnectionChannelsQueryKey,
	listConnectionChannelsQueryKey,
	listConnectionCollectionsQueryKey,
	listConnectionOptOutsQueryKey,
	listConnectionRepositoriesQueryKey,
	listConnectionsQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";
import { retainedRead } from "@/runtime/tanstack-query/retained-read";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** The reads that the result of a sync can change, by the id of their generated operation. */
function readsOfSyncResult(workspaceSlug: string): ReadonlySet<string> {
	const path = { workspaceSlug };
	const connectionPath = { workspaceSlug, connectionId: 0 };
	return new Set(
		[
			getIntegrationCatalogQueryKey({ path }),
			listConnectionsQueryKey({ path }),
			listFailedEventsQueryKey({ path }),
			listConnectionCollectionsQueryKey({ path: connectionPath }),
			listConnectionRepositoriesQueryKey({ path: connectionPath }),
			checkConnectionQueryKey({ path: connectionPath }),
			listConnectionChannelsQueryKey({ path: connectionPath }),
			listAvailableConnectionChannelsQueryKey({ path: connectionPath }),
			listConnectionOptOutsQueryKey({ path: connectionPath }),
			listConnectionSyncJobsQueryKey({ path: connectionPath }),
		].map(([key]) => key._id),
	);
}

/**
 * The overview and the detail page share one read, including what happens when access changes and
 * when a sync ends. `onSyncEnded` refreshes what other modules read of the workspace.
 */
export function useConnectionSyncStatus(
	workspaceSlug: string,
	connectionId: number | undefined,
	onSyncEnded: (connectionId: number) => Promise<void>,
) {
	const reportSyncEnded = useEffectEvent(onSyncEnded);
	const queryClient = useQueryClient();
	const options = getConnectionSyncStatusOptions({
		path: { workspaceSlug, connectionId: connectionId ?? -1 },
	});
	const statusQuery = useQuery({
		...options,
		enabled: connectionId != null,
		refetchInterval: ({ state }) => syncPollInterval(state.data?.activeJob != null),
	});
	useQueryReadRefusal(options.queryKey, statusQuery.isError, statusQuery.error);
	const reading = retainedRead(statusQuery).data;
	const status =
		connectionId != null && reading?.connectionId === connectionId ? reading : undefined;

	const statusConnectionId = status?.connectionId;
	const lastJobId = status?.lastJob?.id;
	const lastSeen = useRef<{ connectionId: number; lastJobId: number | undefined }>(undefined);
	useEffect(() => {
		// A loading or refused status does not say that a sync ended.
		if (statusConnectionId === undefined) {
			return;
		}
		const before = lastSeen.current;
		lastSeen.current = { connectionId: statusConnectionId, lastJobId };
		// Each end moves the last job, also of a sync that started and ended between two reads.
		if (
			before?.connectionId === statusConnectionId &&
			lastJobId !== undefined &&
			before.lastJobId !== lastJobId
		) {
			void invalidateWorkspaceReads(queryClient, workspaceSlug, readsOfSyncResult(workspaceSlug));
			void queryClient.invalidateQueries({
				queryKey: listConnectionProjectsQueryKey({
					path: { workspaceSlug, connectionId: statusConnectionId },
				}),
			});
			void reportSyncEnded(statusConnectionId);
		}
	}, [queryClient, workspaceSlug, statusConnectionId, lastJobId]);

	return { statusQuery, status };
}
