import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { type ReactNode, useId } from "react";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { toast } from "@/lib/toast";

import {
	getConnectionSyncStatusQueryKey,
	getIntegrationCatalogOptions,
	triggerSyncJobMutation,
} from "@/api/@tanstack/react-query.gen";
import { returnedJobMessage } from "@/areas/connections/admin/integrations/sync-format";
import { WorkspaceFailedEventsNotice } from "@/areas/connections/admin/integrations/WorkspaceFailedEventsNotice";
import { WorkspaceIntegrationOverviewCard } from "@/areas/connections/admin/integrations/WorkspaceIntegrationOverviewCard";
import { useConnectionSyncStatus } from "@/areas/connections/hooks/use-connection-sync-status";
import { useFailedEventsCheck } from "@/areas/connections/hooks/use-failed-events-check";
import { liveConnectionId } from "@/areas/connections/lib/live-connection";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Skeleton } from "@/components/ui/skeleton";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { workspaceAdminHead } from "@/lib/page-title";
import { queryLoadState } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/integrations/")({
	head: workspaceAdminHead(PAGE_LABELS.integrations),
	// The same integration can appear in another workspace, so a switch
	// would otherwise leave a sync this workspace never asked for pending on the matching card.
	remountDeps: ({ params }) => params.workspaceSlug,
	component: IntegrationsOverview,
});

function IntegrationsOverview() {
	const { workspaceSlug: slug } = Route.useParams();
	const { administrationWorkspace, chromeWorkspace } = useWorkspaceAccess();
	const current = administrationWorkspace ?? chromeWorkspace;
	const withoutGit = current !== undefined && current.accountLogin === undefined;

	const catalogOptions = getIntegrationCatalogOptions({ path: { workspaceSlug: slug } });
	const catalogQuery = useQuery(catalogOptions);
	useQueryReadRefusal(catalogOptions.queryKey, catalogQuery.isError, catalogQuery.error);
	const { hasFailedEvents, failure: checkFailure } = useFailedEventsCheck(slug);
	const state = queryLoadState(catalogQuery);
	const headingId = useId();
	const retryRef = useFocusOnLeave(headingId);
	const checkRetryRef = useFocusOnLeave(headingId);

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
				{withoutGit && (
					<p className="col-span-full text-sm text-muted-foreground">
						This workspace started without code. To use GitHub or GitLab, create a workspace with
						that provider.
					</p>
				)}
				{(catalogQuery.data ?? [])
					.filter((entry) => !withoutGit || (entry.kind !== "GITHUB" && entry.kind !== "GITLAB"))
					.map((entry) => (
						<IntegrationOverviewCardContainer
							key={`${entry.kind}/${entry.connectionId ?? "new"}`}
							workspaceSlug={slug}
							entry={entry}
						/>
					))}
			</div>
		);
	}

	return (
		<PageLayout>
			<PageHeader
				title={PAGE_LABELS.integrations}
				description="Check the health and sync activity of each connection, and start a sync."
				headingId={catalogQuery.isSuccess ? headingId : undefined}
			/>

			{hasFailedEvents && <WorkspaceFailedEventsNotice workspaceSlug={slug} />}
			{checkFailure !== undefined && state.status === "ready" && (
				<QueryErrorAlert
					title="We could not check for failed events"
					retryRef={checkRetryRef}
					{...checkFailure}
				/>
			)}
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

	const { statusQuery, status } = useConnectionSyncStatus(workspaceSlug, liveConnectionId(entry));

	const triggerSync = useMutation({
		...triggerSyncJobMutation(),
		onSuccess: async (job, { path }) => {
			toast.info(`${entry.displayName}: ${returnedJobMessage(job)}`);
			await queryClient.invalidateQueries({
				queryKey: getConnectionSyncStatusQueryKey({ path }),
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
			status={status}
			statusState={queryLoadState(statusQuery)}
			pending={triggerSync.isPending}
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
