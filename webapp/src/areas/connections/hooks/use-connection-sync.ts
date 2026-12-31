import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { syncPollInterval } from "@/areas/connections/lib/sync-poll";
import { combineReadFailures } from "@/lib/panel-state";
import { toast } from "@/lib/toast";

import {
	getConnectionSyncStatusQueryKey,
	listConnectionSyncJobsOptions,
	listConnectionSyncJobsQueryKey,
	listConnectionSyncResourcesOptions,
	listConnectionSyncResourcesQueryKey,
	triggerSyncJobMutation,
	updateConnectionSyncJobMutation,
} from "@/api/@tanstack/react-query.gen";
import type { IntegrationNextAction, SyncJob, TriggerSyncJobData } from "@/api/types.gen";
import {
	isActiveSyncJob,
	returnedJobMessage,
	type SyncTriggerType,
} from "@/areas/connections/admin/integrations/sync-format";
import type { WorkspaceSyncJobsTableProps } from "@/areas/connections/admin/integrations/WorkspaceSyncJobsTable";
import type { WorkspaceSyncResourcesTableProps } from "@/areas/connections/admin/integrations/WorkspaceSyncResourcesTable";
import type { WorkspaceSyncStatusHeaderProps } from "@/areas/connections/admin/integrations/WorkspaceSyncStatusHeader";
import { syncStatusOf, type SyncConnection } from "@/areas/connections/lib/live-connection";
import { connectionScope } from "@/areas/connections/lib/settings";
import { problemDetailOf, problemIsRetryable } from "@/lib/problem-detail";
import { retainedRead } from "@/runtime/tanstack-query/retained-read";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { useConnectionSyncStatus } from "./use-connection-sync-status";

const JOBS_PAGE_SIZE = 10;

export interface ConnectionSyncOptions extends Pick<
	WorkspaceSyncResourcesTableProps,
	"expectedClassKeys"
> {
	entry: SyncConnection | undefined;
	workspaceSlug: string;
	/** Undefined while the provider's lookup has found no connection; every sync query waits on it. */
	connectionId: number | undefined;
	isConnectionActive: boolean;
	nextAction: IntegrationNextAction | undefined;
	/** The lookup that finds the connection: the status header shows its loading and failure as its own. */
	connectionReads: Parameters<typeof combineReadFailures>[0];
	/** What a cancelled run finishes before it stops, when that is not one resource. */
	cancelsAfter?: string;
	/** False where the level lists what the connection reads itself. */
	readsResources?: boolean;
	/** A detail route can follow the returned run in place of success toasts. */
	onJobReceived?: (job: SyncJob, path: TriggerSyncJobData["path"]) => void;
	/** Provider-owned queries a sync run also changes; invalidated together with status, jobs and resources. */
	invalidateAlso?: () => void;
}

/**
 * The sync plane every integration shares: the unified status, the per-resource ledger, the paged
 * job history, and the trigger and cancel that change them. Each provider hook finds its connection
 * its own way and composes this on top, so the polling cadence, the invalidation set and the toasts
 * are decided once.
 */
export function useConnectionSync({
	workspaceSlug,
	connectionId,
	isConnectionActive,
	nextAction,
	connectionReads,
	entry,
	expectedClassKeys,
	cancelsAfter: cancelUnit,
	readsResources = true,
	onJobReceived,
	invalidateAlso,
}: ConnectionSyncOptions) {
	const cancelsAfter = cancelUnit ?? connectionScope(entry).one;
	const queryClient = useQueryClient();
	const [pagination, setPagination] = useState({ connectionId, page: 0 });
	const jobsPage = pagination.connectionId === connectionId ? pagination.page : 0;
	if (pagination.connectionId !== connectionId) {
		setPagination({ connectionId, page: 0 });
	}
	const hasConnection = connectionId != null;
	const path = { workspaceSlug, connectionId: connectionId ?? -1 };

	const { statusQuery, status: reading } = useConnectionSyncStatus(workspaceSlug, connectionId);
	const status = syncStatusOf(entry, reading);
	const hasActiveJob = status?.activeJob != null;

	const resourcesOptions = listConnectionSyncResourcesOptions({ path });
	const resourcesQuery = useQuery({
		...resourcesOptions,
		enabled: hasConnection && readsResources,
		refetchInterval: syncPollInterval(hasActiveJob),
	});
	useQueryReadRefusal(resourcesOptions.queryKey, resourcesQuery.isError, resourcesQuery.error);
	const resources = retainedRead(resourcesQuery);

	const jobsOptions = listConnectionSyncJobsOptions({
		path,
		query: { page: jobsPage, size: JOBS_PAGE_SIZE },
	});
	const jobsQuery = useQuery({
		...jobsOptions,
		enabled: hasConnection,
		// The status read beside this one can already know the end of a job that this list still shows as active.
		refetchInterval: ({ state }) =>
			syncPollInterval(hasActiveJob || (state.data?.content.some(isActiveSyncJob) ?? false)),
	});
	useQueryReadRefusal(jobsOptions.queryKey, jobsQuery.isError, jobsQuery.error);
	const jobs = retainedRead(jobsQuery);

	const invalidateSyncActivity = async (target = hasConnection ? path : undefined) => {
		const invalidations: Promise<void>[] = [];
		if (target) {
			const keyPath = {
				path: { workspaceSlug: target.workspaceSlug, connectionId: target.connectionId },
			};
			invalidations.push(
				queryClient.invalidateQueries({ queryKey: getConnectionSyncStatusQueryKey(keyPath) }),
				queryClient.invalidateQueries({ queryKey: listConnectionSyncJobsQueryKey(keyPath) }),
				queryClient.invalidateQueries({
					queryKey: listConnectionSyncResourcesQueryKey(keyPath),
				}),
			);
		}
		invalidateAlso?.();
		await Promise.all(invalidations);
	};

	const triggerSync = useMutation({
		...triggerSyncJobMutation(),
		onSuccess: async (job, { path: target }) => {
			if (onJobReceived) {
				onJobReceived(job, target);
			} else {
				toast.info(returnedJobMessage(job));
			}
			await invalidateSyncActivity(target);
		},
		onError: (e) => {
			toast.error("Couldn’t start the sync", { description: problemDetailOf(e) });
		},
	});

	const cancelJob = useMutation({
		...updateConnectionSyncJobMutation(),
		onSuccess: async (job, { path: target }) => {
			if (onJobReceived) {
				onJobReceived(job, target);
			} else {
				toast.success(`Canceling the sync. It stops after the current ${cancelsAfter}.`);
			}
			await invalidateSyncActivity(target);
		},
		onError: (e) => {
			toast.error("Couldn’t cancel the sync", { description: problemDetailOf(e) });
		},
	});

	// Sync and Backfill share one mutation. Only show a pending command for its original connection.
	const isCurrentConnection = (target: TriggerSyncJobData["path"]) =>
		target.workspaceSlug === workspaceSlug && target.connectionId === connectionId;
	const pendingType =
		triggerSync.isPending && isCurrentConnection(triggerSync.variables.path)
			? triggerSync.variables.body.type
			: null;
	const triggeringType: SyncTriggerType | null =
		pendingType === "RECONCILIATION" || pendingType === "BACKFILL" ? pendingType : null;

	const triggerSyncOfType = (type: SyncTriggerType) => {
		if (connectionId == null) {
			return;
		}
		triggerSync.mutate({ path: { workspaceSlug, connectionId }, body: { type } });
	};

	// `onBackfill` is always offered; the header shows it only where the server reports
	// `backfillSupported`, which is the one home for which providers can backfill.
	const headerRetry = combineReadFailures(
		[...connectionReads, hasConnection ? statusQuery : undefined],
		(problem) => !problemIsRetryable(problem),
	);
	let headerState: WorkspaceSyncStatusHeaderProps["state"] = { status: "ready" };
	if (headerRetry) {
		headerState = {
			...headerRetry,
			failedQuery: connectionReads.some(
				(read) => read?.isError === true && read.error === headerRetry.error,
			)
				? "connection"
				: "status",
		};
	} else if (
		connectionReads.some((read) => read?.isPending === true) ||
		(hasConnection && statusQuery.isPending)
	) {
		headerState = { status: "loading" };
	}
	const syncStatusHeaderProps: Omit<WorkspaceSyncStatusHeaderProps, "label" | "actions"> = {
		status,
		entry,
		state: headerState,
		isConnectionActive,
		nextAction,
		pendingCommand:
			cancelJob.isPending && isCurrentConnection(cancelJob.variables.path)
				? "CANCEL"
				: triggeringType,
		onSync: () => triggerSyncOfType("RECONCILIATION"),
		onBackfill: () => triggerSyncOfType("BACKFILL"),
		onCancel: () => {
			const jobId = status?.activeJob?.id;
			if (connectionId == null || jobId == null) {
				return;
			}
			cancelJob.mutate({
				path: { workspaceSlug, connectionId, jobId },
				body: { cancelRequested: true },
			});
		},
	};

	return {
		/** Lets a provider poll its own queries on the same adaptive cadence as the sync plane. */
		hasActiveJob,
		invalidateSyncActivity: () => {
			void invalidateSyncActivity();
		},
		syncStatusHeaderProps,
		syncResourcesProps: {
			resources: resources.data ?? [],
			state: resources.state,
			entry,
			expectedClassKeys,
		} satisfies WorkspaceSyncResourcesTableProps,
		jobHistoryProps: {
			entry,
			jobs: jobs.data?.content ?? [],
			state: jobs.state,
			page: jobsPage,
			totalPages: jobs.data?.totalPages ?? 1,
			onPageChange: (page: number) => setPagination({ connectionId, page }),
		} satisfies WorkspaceSyncJobsTableProps,
	};
}
