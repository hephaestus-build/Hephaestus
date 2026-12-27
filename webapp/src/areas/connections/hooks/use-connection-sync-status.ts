import { useQuery } from "@tanstack/react-query";
import { getConnectionSyncStatusOptions } from "@/api/@tanstack/react-query.gen";
import { syncPollInterval } from "@/areas/connections/admin/integrations/sync-format";
import { retainedRead } from "@/runtime/tanstack-query/retained-read";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** The overview and the detail page share one read, including what happens when access changes. */
export function useConnectionSyncStatus(
	workspaceSlug: string,
	connectionId: number | undefined,
	livePushUnavailable: boolean,
) {
	const options = getConnectionSyncStatusOptions({
		path: { workspaceSlug, connectionId: connectionId ?? -1 },
	});
	const statusQuery = useQuery({
		...options,
		enabled: connectionId != null,
		refetchInterval: (query) =>
			syncPollInterval(query.state.data?.activeJob != null, livePushUnavailable),
	});
	useQueryReadRefusal(options.queryKey, statusQuery.isError, statusQuery.error);
	return {
		statusQuery,
		status: connectionId == null ? undefined : retainedRead(statusQuery).data,
	};
}
