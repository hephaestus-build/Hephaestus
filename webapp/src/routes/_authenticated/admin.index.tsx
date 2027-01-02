import { type UseQueryResult, useQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { useConfigurationReadiness } from "@/modules/operations/installation/use-configuration-readiness";
import { useRelease } from "@/modules/operations/releases/use-release";

import { panelState, readRetry } from "@/lib/panel-state";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { problemIsRetryable } from "@/lib/problem-detail";
import { RecentAuthActivityContainer } from "@/modules/accounts/audit/RecentAuthActivityContainer";
import {
	InstanceConfigurationReadinessCard,
	type InstanceConfigurationReadinessCardState,
} from "@/modules/operations/installation/InstanceConfigurationReadinessCard";
import { WorkspaceTotals } from "@/modules/operations/installation/WorkspaceTotals";
import {
	InstanceReleaseCard,
	type InstanceReleaseCardState,
} from "@/modules/operations/releases/InstanceReleaseCard";
import { allWorkspacesOptions } from "@/modules/organizations/workspaces/workspace-cache";
import { instanceAdminHead } from "@/modules/platform/navigation/shared/page-title";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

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
	const { releaseQuery, releaseCheck } = useRelease();
	const readinessQuery = useConfigurationReadiness();
	const workspacesQuery = useQuery(allWorkspacesOptions());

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

			<InstanceConfigurationReadinessCard state={readinessState} />

			<InstanceReleaseCard state={releaseState} />

			<WorkspaceTotals
				state={panelState(workspacesQuery, (workspaces) => ({
					status: "ready" as const,
					workspaces,
				}))}
			/>
			<RecentAuthActivityContainer />
		</PageLayout>
	);
}
