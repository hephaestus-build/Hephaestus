import { createFileRoute } from "@tanstack/react-router";
import { z } from "zod";
import { WorkspaceProviderResourceCleanups } from "@/routes/_authenticated/-provider-resource-cleanup";
import {
	requireWorkspaceAdmin,
	workspaceAdminAccess,
} from "@/routes/_authenticated/w/$workspaceSlug/-require-workspace-admin";
import { ServiceFailedEvents } from "./-ServiceFailedEvents";

import { useState } from "react";
import { WorkspaceConnectionStateNotice } from "@/areas/connections/admin/integrations/WorkspaceConnectionStateNotice";
import { WorkspaceJobHistoryCard } from "@/areas/connections/admin/integrations/WorkspaceJobHistoryCard";
import { WorkspaceSlackChannelsSettings } from "@/areas/connections/admin/integrations/WorkspaceSlackChannelsSettings";
import { WorkspaceSlackConnectionSettings } from "@/areas/connections/admin/integrations/WorkspaceSlackConnectionSettings";
import { WorkspaceSyncResourcesTable } from "@/areas/connections/admin/integrations/WorkspaceSyncResourcesTable";
import { WorkspaceSyncStatusHeader } from "@/areas/connections/admin/integrations/WorkspaceSyncStatusHeader";
import { useSlackIntegration } from "@/areas/connections/hooks/use-slack-integration";
import { PageBack, workspaceIntegrationsBackParent } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Skeleton } from "@/components/ui/skeleton";
import { workspaceAdminHead } from "@/lib/page-title";

import { useConnectResult } from "./-connect-result";
import { connectResultSearch } from "./-connect-result-search";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/integrations/slack")({
	staticData: { workspaceAccess: workspaceAdminAccess },
	beforeLoad: requireWorkspaceAdmin,
	head: workspaceAdminHead("Slack"),
	validateSearch: z.object({
		cleanupConnection: z.number().int().positive().optional().catch(undefined),
		...connectResultSearch,
	}),
	remountDeps: ({ params }) => params.workspaceSlug,
	component: SlackIntegrationPage,
});

function SlackIntegrationPage() {
	const [showSyncDetails, setShowSyncDetails] = useState(false);
	const { workspaceSlug: slug } = Route.useParams();
	const search = Route.useSearch();
	const { cleanupConnection } = search;
	const slack = useSlackIntegration(slug, { confirmsConnect: search.status === "success" });
	useConnectResult("Slack", search, slack.connectionStored);
	const cleanupId = cleanupConnection ?? slack.cleanupConnectionId;
	const { hasConnection } = slack;
	const ready = !slack.isLoading && !slack.loadError;
	// A failed refresh that kept the connection leaves its management, and the drafts and pending
	// requests open in it, mounted beside the failure.
	const manageable = ready || slack.connectionRetained;
	const notEnabled = slack.connectionSettingsProps.state === "not-enabled";

	return (
		<PageLayout>
			<PageHeader
				back={<PageBack parent={workspaceIntegrationsBackParent(slug)} />}
				title="Slack"
				description="Manage the Slack connection and choose which channels to monitor."
			/>

			{slack.isLoading && <Skeleton className="h-48 w-full" />}

			{slack.loadFailure !== undefined && (
				<QueryErrorAlert title="We could not load the Slack connection" {...slack.loadFailure} />
			)}

			{ready && hasConnection && (
				<WorkspaceConnectionStateNotice
					problem={slack.problem}
					kind="SLACK"
					displayName="Slack"
					notEnabled={notEnabled}
				/>
			)}

			{ready && hasConnection && (
				<WorkspaceSyncStatusHeader
					label="Slack"
					notEnabled={notEnabled}
					{...slack.syncStatusHeaderProps}
				/>
			)}

			{manageable && <WorkspaceSlackConnectionSettings {...slack.connectionSettingsProps} />}

			{/* Without Slack on this instance nobody can connect it or manage its channels. */}
			{manageable && slack.connectionSettingsProps.state !== "not-enabled" && (
				<WorkspaceSlackChannelsSettings {...slack.channelsSettingsProps} />
			)}

			{hasConnection && (
				<Section
					title="Channel sync state"
					fold={
						manageable && slack.connectionSettingsProps.state !== "not-enabled"
							? { open: showSyncDetails, onOpenChange: setShowSyncDetails }
							: undefined
					}
				>
					<WorkspaceSyncResourcesTable {...slack.syncResourcesProps} />
				</Section>
			)}

			{hasConnection && <WorkspaceJobHistoryCard {...slack.jobHistoryProps} />}
			{typeof cleanupId === "number" && (
				<WorkspaceProviderResourceCleanups
					key={`${slug}/${cleanupId}`}
					workspaceSlug={slug}
					connectionId={cleanupId}
				/>
			)}
			<ServiceFailedEvents workspaceSlug={slug} provider="SLACK" />
		</PageLayout>
	);
}
