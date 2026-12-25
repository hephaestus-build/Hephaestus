import { type UseQueryResult, useQuery } from "@tanstack/react-query";
import { getConnectionSyncStatusOptions } from "@/api/@tanstack/react-query.gen";
import { syncPollInterval } from "@/areas/connections/admin/integrations/sync-format";
import { readRetry } from "@/components/common/panel-state";
import { queryErrorIsRetryable } from "@/components/common/QueryErrorAlert";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/**
 * A sync read as its table shows it. A retryable failed refresh keeps the rows this key last read,
 * with the failure beside them. A refusal, or a read that never succeeded, shows no rows.
 */
export function syncRead<TData>(query: UseQueryResult<TData, unknown>) {
	if (query.isRefetchError && queryErrorIsRetryable(query.error)) {
		const refreshFailure: RefreshFailure = {
			error: query.error,

			...readRetry(query),
		};
		return { data: query.data, isError: false, refreshFailure };
	}
	return {
		data: query.isError ? undefined : query.data,
		isError: query.isError,
		refreshFailure: undefined,
	};
}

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
	return { statusQuery, status: connectionId == null ? undefined : syncRead(statusQuery).data };
}
