import {
	getConnectionSyncStatusOptions,
	listConnectionSyncJobsQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { GetConnectionSyncStatusData, ListConnectionSyncJobsData } from "@/api/types.gen";

export const syncStatusRead = (path: GetConnectionSyncStatusData["path"]) =>
	getConnectionSyncStatusOptions({ path });

export const syncJobsKey = (path: ListConnectionSyncJobsData["path"]) =>
	listConnectionSyncJobsQueryKey({ path });
