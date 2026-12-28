import { useMutation, useQueries, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, Link } from "@tanstack/react-router";
import { type ReactNode, useId } from "react";
import { z } from "zod";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { toast } from "@/lib/toast";
import {
	requireWorkspaceAdmin,
	workspaceAdminAccess,
} from "@/routes/_authenticated/w/$workspaceSlug/-require-workspace-admin";

import {
	getConnectionSyncStatusQueryKey,
	listIdentityProvidersOptions,
	getIntegrationCatalogOptions,
	triggerSyncJobMutation,
	listFailedEventsOptions,
	listWorkspaceNoticesOptions,
} from "@/api/@tanstack/react-query.gen";
import type { IntegrationCatalogEntry } from "@/api/types.gen";
import { returnedJobMessage } from "@/areas/connections/admin/integrations/sync-format";
import { WorkspaceFailedEventsNotice } from "@/areas/connections/admin/integrations/WorkspaceFailedEventsNotice";
import { WorkspaceIntegrationOverviewCard } from "@/areas/connections/admin/integrations/WorkspaceIntegrationOverviewCard";
import { useConnectionSyncStatus } from "@/areas/connections/hooks/use-connection-sync-status";
import { useFailedEventsCheck } from "@/areas/connections/hooks/use-failed-events-check";
import { liveConnectionId } from "@/areas/connections/lib/live-connection";
import { syncPollInterval } from "@/areas/connections/lib/sync-poll";
import { WorkspaceNotices } from "@/areas/delivery/notices/WorkspaceNotices";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Skeleton } from "@/components/ui/skeleton";
import { Toggle } from "@/components/ui/toggle";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { workspaceAdminHead } from "@/lib/page-title";
import { panelState, queryLoadState } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { integrationDetail } from "@/lib/provider/integration-details";
import { useSearchState } from "@/lib/search-params";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/integrations/")({
	staticData: { workspaceAccess: workspaceAdminAccess },
	beforeLoad: requireWorkspaceAdmin,
	validateSearch: z.object({ attention: z.boolean().optional().catch(undefined) }),
	head: workspaceAdminHead(PAGE_LABELS.integrations),
	// The same integration can appear in another workspace, so a switch
	// would otherwise leave a sync this workspace never asked for pending on the matching card.
	remountDeps: ({ params }) => params.workspaceSlug,
	component: IntegrationsOverview,
});

function IntegrationsOverview() {
	const { workspaceSlug: slug } = Route.useParams();
	const { attention } = Route.useSearch();
	const setSearch = useSearchState();

	const catalogOptions = getIntegrationCatalogOptions({ path: { workspaceSlug: slug } });
	const catalogQuery = useQuery(catalogOptions);
	useQueryReadRefusal(catalogOptions.queryKey, catalogQuery.isError, catalogQuery.error);
	const noticesOptions = listWorkspaceNoticesOptions({ path: { workspaceSlug: slug } });
	const noticesQuery = useQuery(noticesOptions);
	useQueryReadRefusal(noticesOptions.queryKey, noticesQuery.isError, noticesQuery.error);
	const { hasFailedEvents, failure: checkFailure } = useFailedEventsCheck(slug);
	const state = queryLoadState(catalogQuery);
	const catalogEntries = catalogQuery.data ?? [];
	const entries = catalogEntries.filter(
		({ kind }) => integrationDetail(kind).personalSetup === undefined,
	);
	const providers = useQuery(listIdentityProvidersOptions());
	const availableToPair = (providers.data ?? []).flatMap(
		({ providerType, displayName }): IntegrationCatalogEntry[] =>
			providerType === undefined || integrationDetail(providerType).personalSetup === undefined
				? []
				: [
						{
							kind: providerType,
							displayName: displayName ?? providerType,
							credentialsStored: false,
							managedAtProvider: false,
							nextAction: "NONE",
						},
					],
	);
	const personal = new Map(
		[...availableToPair, ...catalogEntries]
			.filter(({ kind }) => integrationDetail(kind).personalSetup !== undefined)
			.map((entry) => [entry.kind, entry]),
	);
	const issueChecks = useQueries({
		queries: entries.map(({ kind }) => ({
			...listFailedEventsOptions({
				path: { workspaceSlug: slug },
				query: { size: 1, provider: kind },
			}),
			refetchInterval: syncPollInterval(false),
		})),
	});
	const needsAttention = entries.filter((entry, index) => {
		const check = issueChecks[index];
		return entry.problem != null || (check?.isSuccess === true && check.data.content.length > 0);
	});
	const checked = catalogQuery.isSuccess && issueChecks.every((check) => check.isSuccess);
	const filtered = attention === true ? needsAttention : [...entries, ...personal.values()];
	const headingId = useId();
	const retryRef = useFocusOnLeave(headingId);
	const checkRetryRef = useFocusOnLeave(headingId);
	const filterRef = useFocusOnLeave(headingId);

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
	} else if (
		state.status === "loading" ||
		(attention === true && issueChecks.some((check) => check.isPending))
	) {
		catalog = (
			<div className="grid items-start gap-4 sm:grid-cols-2">
				<Skeleton className="h-40 w-full" />
				<Skeleton className="h-40 w-full" />
			</div>
		);
	} else if (attention === true && filtered.length === 0) {
		catalog = (
			<p>
				{issueChecks.some((check) => check.isError)
					? "We could not check all integrations."
					: "No integrations need an admin."}
			</p>
		);
	} else {
		catalog = (
			<div className="grid items-start gap-4 sm:grid-cols-2">
				{filtered.map((entry) => (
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
			{(attention === true ||
				(catalogQuery.isSuccess && (!checked || needsAttention.length > 0))) && (
				<Toggle
					ref={filterRef}
					className="w-fit"
					variant="outline"
					pressed={attention === true}
					onPressedChange={(pressed) => {
						void setSearch((previous) => ({
							...previous,
							attention: pressed ? true : undefined,
						}));
					}}
				>
					Needs an admin{checked ? ` · ${needsAttention.length}` : ""}
				</Toggle>
			)}
			{catalog}
			<WorkspaceNotices
				workspaceSlug={slug}
				state={panelState(noticesQuery, (notices) => ({ status: "ready" as const, notices }))}
			/>
			<p className="text-sm text-muted-foreground">
				Looking for the AI provider?{" "}
				<Link
					className="underline underline-offset-4"
					to="/w/$workspaceSlug/models"
					params={{ workspaceSlug: slug }}
				>
					AI models
				</Link>
			</p>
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
