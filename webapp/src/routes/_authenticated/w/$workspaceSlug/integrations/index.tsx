import { useMutation, useQueries, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { type ReactNode, useId } from "react";
import { SettingGroup } from "@/components/patterns/forms/SettingGroup";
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
	listLatestFeedbackPostsOptions,
} from "@/api/@tanstack/react-query.gen";
import type { LatestFeedbackPost, IntegrationCatalogEntry, WorkspaceNotice } from "@/api/types.gen";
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
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { workspaceAdminHead } from "@/lib/page-title";
import { queryLoadState, readRetry } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { integrationDetail } from "@/lib/provider/integration-details";

import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/integrations/")({
	staticData: { workspaceAccess: workspaceAdminAccess },
	beforeLoad: requireWorkspaceAdmin,
	head: workspaceAdminHead(PAGE_LABELS.integrations),
	// The same integration can appear in another workspace, so a switch
	// would otherwise leave a sync this workspace never asked for pending on the matching card.
	remountDeps: ({ params }) => params.workspaceSlug,
	component: IntegrationsOverview,
});

function IntegrationsOverview() {
	const { workspaceSlug: slug } = Route.useParams();

	const catalogOptions = getIntegrationCatalogOptions({ path: { workspaceSlug: slug } });
	const catalogQuery = useQuery(catalogOptions);
	useQueryReadRefusal(catalogOptions.queryKey, catalogQuery.isError, catalogQuery.error);
	const noticesOptions = listWorkspaceNoticesOptions({ path: { workspaceSlug: slug } });
	const noticesQuery = useQuery(noticesOptions);
	useQueryReadRefusal(noticesOptions.queryKey, noticesQuery.isError, noticesQuery.error);
	const { failedProvider, failure: checkFailure } = useFailedEventsCheck(slug);
	const state = queryLoadState(catalogQuery);
	const catalogEntries = catalogQuery.data ?? [];
	const entries = catalogEntries.filter(
		({ kind }) => integrationDetail(kind).personalSetup === undefined,
	);
	const { hasAdminMembership, chromeWorkspaceSlug } = useWorkspaceAccess();
	const canReadPosts =
		chromeWorkspaceSlug === slug &&
		hasAdminMembership &&
		entries.some(
			(entry) =>
				entry.connectionState === "ACTIVE" && (entry.kind === "GITHUB" || entry.kind === "GITLAB"),
		);
	const postsOptions = listLatestFeedbackPostsOptions({ path: { workspaceSlug: slug } });
	const posts = useQuery({ ...postsOptions, enabled: canReadPosts });
	useQueryReadRefusal(postsOptions.queryKey, posts.isError, posts.error);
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
	const closedNotices = (noticesQuery.data ?? []).filter(({ closedAt }) => closedAt != null);
	const openNotices = (noticesQuery.data ?? []).filter(({ closedAt }) => closedAt == null);
	const cards = [...entries, ...personal.values()]
		.map((entry, index) => {
			const notices = openNotices.filter(({ tool }) => tool === entry.kind);
			const hasFailedEvent =
				entry.kind === failedProvider || (issueChecks[index]?.data?.content.length ?? 0) > 0;
			return { entry, notices, hasFailedEvent };
		})
		.sort((left, right) => Number(needsRepair(right)) - Number(needsRepair(left)));
	const firstRepair = cards.find(
		({ entry, notices }) =>
			entry.connectionState === "ACTIVE" &&
			entry.noActionReason !== "NOT_ENABLED" &&
			(entry.problem != null || notices.length > 0),
	);
	const kindsWithCards = new Set(cards.map(({ entry }) => entry.kind));
	const orphanNotices = openNotices.filter(({ tool }) => !kindsWithCards.has(tool));
	const headingId = useId();
	const retryRef = useFocusOnLeave(headingId);
	const checkRetryRef = useFocusOnLeave(headingId);
	const noticesRetryRef = useFocusOnLeave(headingId);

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
			<div className="divide-y border-y">
				<Skeleton className="h-32 w-full" />
				<Skeleton className="h-32 w-full" />
			</div>
		);
	} else {
		catalog = (
			<SettingGroup title="Integrations" titleHidden className="border-b">
				{cards.map(({ entry, notices, hasFailedEvent }) => (
					<IntegrationOverviewCardContainer
						key={`${entry.kind}/${entry.connectionId ?? "new"}`}
						workspaceSlug={slug}
						primaryRepair={entry === firstRepair?.entry}
						entry={entry}
						notices={notices}
						latestPost={
							canReadPosts && !posts.isError
								? posts.data?.find((post) => post.location === entry.kind)
								: undefined
						}
						hasFailedEvent={hasFailedEvent}
					/>
				))}
			</SettingGroup>
		);
	}

	return (
		<PageLayout>
			<PageHeader title={PAGE_LABELS.integrations} headingId={headingId} />

			{state.status !== "loading" &&
				failedProvider !== undefined &&
				!kindsWithCards.has(failedProvider) && <WorkspaceFailedEventsNotice workspaceSlug={slug} />}
			{state.status !== "loading" && orphanNotices.length > 0 && (
				<WorkspaceNotices workspaceSlug={slug} notices={orphanNotices} />
			)}
			{noticesQuery.isError && !noticesQuery.data && (
				<QueryErrorAlert
					title="We could not load connection notices"
					error={noticesQuery.error}
					retryRef={noticesRetryRef}
					retrySubject="connection notices"
					{...readRetry(noticesQuery)}
				/>
			)}
			{checkFailure !== undefined && state.status === "ready" && (
				<QueryErrorAlert
					title="We could not check for failed events"
					retryRef={checkRetryRef}
					{...checkFailure}
				/>
			)}
			{canReadPosts && posts.isError && (
				<QueryErrorAlert
					title="We could not load recent feedback posts"
					error={posts.error}
					{...readRetry(posts)}
				/>
			)}
			{catalog}
			{state.status === "ready" && closedNotices.length > 0 && (
				<WorkspaceNotices workspaceSlug={slug} notices={closedNotices} />
			)}
		</PageLayout>
	);
}

function needsRepair({
	entry,
	notices,
	hasFailedEvent,
}: {
	entry: IntegrationCatalogEntry;
	notices: WorkspaceNotice[];
	hasFailedEvent: boolean;
}) {
	return entry.problem != null || notices.length > 0 || hasFailedEvent;
}

function IntegrationOverviewCardContainer({
	primaryRepair,
	workspaceSlug,
	entry,
	latestPost,
	notices,
	hasFailedEvent,
}: {
	primaryRepair: boolean;
	latestPost?: LatestFeedbackPost;
	workspaceSlug: string;
	entry: IntegrationCatalogEntry;
	notices: WorkspaceNotice[];
	hasFailedEvent: boolean;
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
			primaryRepair={primaryRepair}
			latestPost={latestPost}
			workspaceSlug={workspaceSlug}
			entry={entry}
			notices={notices}
			hasFailedEvent={hasFailedEvent}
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
