import { type UseQueryResult, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";

import { panelState, readRetry } from "@/lib/panel-state";

import {
	adminGetConfigurationReadinessOptions,
	adminCheckReleaseMutation,
	adminGetReleaseOptions,
	adminGetReleaseQueryKey,
	adminGetSilentModeOptions,
	adminListAuthEventsOptions,
	adminListWorkspacesOptions,
} from "@/api/@tanstack/react-query.gen";
import { SilentModeStatusCard } from "@/areas/context/items/commands/admin/SilentModeStatusCard";
import {
	InstanceConfigurationReadinessCard,
	type InstanceConfigurationReadinessCardState,
} from "@/areas/operations/installation/admin/InstanceConfigurationReadinessCard";
import { WorkspaceTotals } from "@/areas/operations/installation/admin/WorkspaceTotals";
import {
	InstanceReleaseCard,
	type InstanceReleaseCardState,
} from "@/areas/operations/releases/admin/InstanceReleaseCard";
import { RecentAuthActivityCard } from "@/areas/platform/audit/admin/RecentAuthActivityCard";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { problemIsRetryable } from "@/lib/problem-detail";
import { instanceAdminHead } from "@/modules/platform/navigation/shared/page-title";
import { useAuth } from "@/runtime/auth/AuthContext";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const Route = createFileRoute("/_authenticated/admin/")({
	head: instanceAdminHead(PAGE_LABELS["instance-overview"]),
	component: AdminOverviewPage,
});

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

function AdminOverviewPage() {
	const { getUserId } = useAuth();
	const queryClient = useQueryClient();
	const releaseOptions = adminGetReleaseOptions();
	const releaseQuery = useQuery(releaseOptions);
	useQueryReadRefusal(releaseOptions.queryKey, releaseQuery.isError, releaseQuery.error);
	// A check's answer reaches the card only through a fresh read, so a read that is refused by
	// the time the check returns stays refused.
	const releaseCheck = useMutation({
		...adminCheckReleaseMutation(),
		onSuccess: async () => queryClient.invalidateQueries({ queryKey: adminGetReleaseQueryKey() }),
	});
	const readinessOptions = adminGetConfigurationReadinessOptions();
	const readinessQuery = useQuery(readinessOptions);
	useQueryReadRefusal(readinessOptions.queryKey, readinessQuery.isError, readinessQuery.error);
	const silentModeQuery = useQuery(adminGetSilentModeOptions());
	const workspacesQuery = useQuery(adminListWorkspacesOptions());
	const eventsQuery = useQuery(adminListAuthEventsOptions({ query: { size: 8 } }));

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

	return (
		<PageLayout>
			<PageHeader title={PAGE_LABELS["instance-overview"]} />

			<SilentModeStatusCard
				readerId={getUserId()}
				state={panelState(silentModeQuery, (silentMode) => ({
					status: "ready" as const,
					silentMode,
				}))}
			/>

			<InstanceConfigurationReadinessCard state={readinessState} />

			<InstanceReleaseCard state={releaseState} />

			<WorkspaceTotals
				state={panelState(workspacesQuery, (workspaces) => ({
					status: "ready" as const,
					workspaces,
				}))}
			/>
			<RecentAuthActivityCard
				state={panelState(eventsQuery, (page) => ({
					status: "ready" as const,
					events: page.content,
				}))}
			/>
		</PageLayout>
	);
}
