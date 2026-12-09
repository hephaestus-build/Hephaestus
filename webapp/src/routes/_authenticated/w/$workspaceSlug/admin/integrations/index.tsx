import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { PlugZap } from "lucide-react";
import { type ReactNode, useId } from "react";
import { toast } from "@/lib/toast";

import {
	getConnectionSyncStatusOptions,
	getConnectionSyncStatusQueryKey,
	getIntegrationCatalogOptions,
	triggerSyncJobMutation,
} from "@tumaet/hephaestus-ui/query/@tanstack/react-query.gen";
import { returnedJobMessage, syncPollInterval } from "@/components/admin/integrations/sync-format";
import { WorkspaceIntegrationOverviewCard } from "@/components/admin/integrations/WorkspaceIntegrationOverviewCard";
import { readRetry, queryLoadState } from "@/components/common/panel-state";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { useFocusOnLeave } from "@/components/common/use-focus-on-leave";
import { PageHeader } from "@/components/layout/PageHeader";
import { PageLayout } from "@/components/layout/PageLayout";
import { Skeleton } from "@/components/ui/skeleton";
import { useLivePushUnavailable } from "@/hooks/use-sync-liveness";
import { workspaceAdminHead } from "@/lib/page-title";
import { problemDetailOf } from "@/lib/problem-detail";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/integrations/")({
	head: workspaceAdminHead("Integrations"),
	// The cards are keyed by integration kind, which is the same key in every workspace, so a switch
	// would otherwise leave a sync this workspace never asked for pending on the matching card.
	remountDeps: ({ params }) => params.workspaceSlug,
	component: IntegrationsOverview,
});

function IntegrationsOverview() {
	const { workspaceSlug: slug } = Route.useParams();

	const catalogQuery = useQuery(getIntegrationCatalogOptions({ path: { workspaceSlug: slug } }));
	const state = queryLoadState(catalogQuery);
	const headingId = useId();
	const retryRef = useFocusOnLeave(headingId);

	let catalog: ReactNode;
	if (state.status === "error") {
		catalog = (
			<QueryErrorAlert
				error={state.error}
				title="We could not load the integration catalog"
				onRetry={state.onRetry}
				pending={state.pending}
				retryRef={retryRef}
			/>
		);
	} else if (state.status === "loading") {
		catalog = (
			<div className="grid items-stretch gap-4 sm:grid-cols-2">
				<Skeleton className="h-40 w-full" />
				<Skeleton className="h-40 w-full" />
			</div>
		);
	} else {
		catalog = (
			<div className="grid items-stretch gap-4 sm:grid-cols-2">
				{(catalogQuery.data ?? []).map((entry) => (
					<IntegrationOverviewCardContainer key={entry.kind} workspaceSlug={slug} entry={entry} />
				))}
			</div>
		);
	}

	return (
		<PageLayout>
			<PageHeader
				icon={<PlugZap />}
				title="Integrations"
				description="Check the health and sync activity of each connection, and start a sync."
				headingId={catalogQuery.isSuccess ? headingId : undefined}
			/>

			{catalog}
		</PageLayout>
	);
}

function IntegrationOverviewCardContainer({
	workspaceSlug,
	entry,
}: {
	workspaceSlug: string;
	entry: Parameters<typeof WorkspaceIntegrationOverviewCard>[0]["entry"];
}) {
	const queryClient = useQueryClient();
	const { connectionId } = entry;
	const livePushUnavailable = useLivePushUnavailable();

	const statusQuery = useQuery({
		...getConnectionSyncStatusOptions({
			path: { workspaceSlug, connectionId: connectionId ?? -1 },
		}),
		enabled: entry.connected && connectionId != null,
		refetchInterval: (query) =>
			syncPollInterval(query.state.data?.activeJob != null, livePushUnavailable),
	});

	const triggerSync = useMutation({
		...triggerSyncJobMutation(),
		onSuccess: async (job) => {
			if (connectionId == null) {
				return;
			}
			toast.message(`${entry.displayName}: ${returnedJobMessage(job)}`);
			await queryClient.invalidateQueries({
				queryKey: getConnectionSyncStatusQueryKey({ path: { workspaceSlug, connectionId } }),
			});
		},
		onError: (e) => {
			toast.error(`We could not start the ${entry.displayName} sync`, {
				description: problemDetailOf(e),
			});
		},
	});

	return (
		<WorkspaceIntegrationOverviewCard
			workspaceSlug={workspaceSlug}
			entry={entry}
			status={statusQuery.data}
			isStatusLoading={statusQuery.isLoading}
			isStatusError={statusQuery.isError}
			statusError={statusQuery.error}
			onRetryStatus={readRetry(statusQuery).onRetry}
			statusRetryPending={readRetry(statusQuery).pending}
			isTriggering={triggerSync.isPending}
			onSync={() => {
				if (connectionId == null) {
					return;
				}
				triggerSync.mutate({
					path: { workspaceSlug, connectionId },
					body: { type: "RECONCILIATION" },
				});
			}}
		/>
	);
}
