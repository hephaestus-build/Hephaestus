import { type UseQueryResult, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
	adminCheckReleaseMutation,
	adminGetConfigurationReadinessOptions,
	adminGetInstanceOverviewQueryKey,
	adminGetReleaseOptions,
	adminGetReleaseQueryKey,
} from "@/api/@tanstack/react-query.gen";
import {
	InstanceConfigurationReadinessCard,
	type InstanceConfigurationReadinessCardState,
} from "@/areas/operations/admin/instance/InstanceConfigurationReadinessCard";
import {
	InstanceReleaseCard,
	type InstanceReleaseCardState,
} from "@/areas/operations/admin/instance/InstanceReleaseCard";
import { readRetry } from "@/lib/panel-state";
import { problemIsRetryable } from "@/lib/problem-detail";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/**
 * What a card may show from a read. A retryable failed refresh keeps the last answer with the
 * failure beside it. A refusal, or any read that never succeeded, shows nothing.
 */
function lastRead<TData>(query: UseQueryResult<TData, unknown>): {
	data: TData | undefined;
	refreshFailure?: RefreshFailure;
} {
	if (query.isRefetchError && problemIsRetryable(query.error)) {
		return {
			data: query.data,
			refreshFailure: {
				error: query.error,

				...readRetry(query),
			},
		};
	}
	return { data: query.isError ? undefined : query.data };
}

export function useServerReadiness() {
	const queryClient = useQueryClient();
	const releaseOptions = adminGetReleaseOptions();
	const releaseQuery = useQuery(releaseOptions);
	useQueryReadRefusal(releaseOptions.queryKey, releaseQuery.isError, releaseQuery.error);
	// A check's answer reaches the card only through a fresh read, so a read that is refused by
	// the time the check returns stays refused.
	const releaseCheck = useMutation({
		...adminCheckReleaseMutation(),
		onSuccess: async () =>
			Promise.all([
				queryClient.invalidateQueries({ queryKey: adminGetReleaseQueryKey() }),
				queryClient.invalidateQueries({ queryKey: adminGetInstanceOverviewQueryKey() }),
			]),
	});
	const readinessOptions = adminGetConfigurationReadinessOptions();
	const readinessQuery = useQuery(readinessOptions);
	useQueryReadRefusal(readinessOptions.queryKey, readinessQuery.isError, readinessQuery.error);

	const retryRelease = readRetry(releaseQuery);
	const release = lastRead(releaseQuery);
	let releaseState: InstanceReleaseCardState;
	if (release.data !== undefined) {
		releaseState = {
			status: "ready",
			release: release.data,
			refreshFailure: release.refreshFailure,
			check: releaseCheck.isError
				? { status: "error", error: releaseCheck.error }
				: { status: releaseCheck.status },
			onCheck: () => releaseCheck.mutate({}),
		};
	} else if (releaseQuery.isPending) {
		releaseState = { status: "loading" };
	} else {
		releaseState = { status: "error", error: releaseQuery.error, ...retryRelease };
	}

	const retryReadiness = readRetry(readinessQuery);
	const readiness = lastRead(readinessQuery);
	let readinessState: InstanceConfigurationReadinessCardState;
	if (readiness.data !== undefined) {
		readinessState =
			readiness.data.length > 0
				? { status: "ready", facts: readiness.data, refreshFailure: readiness.refreshFailure }
				: { status: "empty", refreshFailure: readiness.refreshFailure };
	} else if (readinessQuery.isPending) {
		readinessState = { status: "loading" };
	} else {
		readinessState = { status: "error", error: readinessQuery.error, ...retryReadiness };
	}

	const cards = (
		<>
			<div id="configuration" className="space-y-2">
				<InstanceConfigurationReadinessCard state={readinessState} />
				<p className="text-sm text-muted-foreground">
					Use your monitoring to check server uptime and backups.
				</p>
			</div>
			<div id="release">
				<InstanceReleaseCard state={releaseState} />
			</div>
		</>
	);
	return { cards, release: release.data, configuration: readiness.data };
}
