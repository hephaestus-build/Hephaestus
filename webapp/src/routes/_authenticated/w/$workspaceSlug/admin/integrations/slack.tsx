import { createFileRoute } from "@tanstack/react-router";
import { z } from "zod";
import {
	MissingConnection,
	WorkspaceProviderResourceCleanups,
} from "@/routes/_authenticated/-provider-resource-cleanup";

import { SlackOptOutsCard } from "@/areas/connections/admin/integrations/SlackOptOutsCard";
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
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";
import { workspaceAdminHead } from "@/lib/page-title";

import { useConnectResult } from "./-connect-result";
import { connectionSearch, connectResultSearch } from "./-connect-result-search";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/integrations/slack")({
	head: workspaceAdminHead("Slack"),
	validateSearch: z.object({
		...connectionSearch,
		...connectResultSearch,
	}),
	remountDeps: ({ params, search }) => [params.workspaceSlug, search.connectionId],
	component: SlackIntegrationPage,
});

function SlackIntegrationPage() {
	const { workspaceSlug: slug } = Route.useParams();
	const search = Route.useSearch();
	const { cleanupConnection } = search;
	const slack = useSlackIntegration(slug, {
		connectionId: search.connectionId,
		confirmsConnect: search.status === "success",
	});
	useConnectResult("Slack", search, slack.connectionStored);
	const cleanupId = cleanupConnection ?? slack.cleanupConnectionId;
	const { hasConnection } = slack;
	const ready = !slack.isLoading && !slack.loadError;
	// A failed refresh that kept the connection leaves its management, and the drafts and pending
	// requests open in it, mounted beside the failure.
	const manageable = ready || slack.connectionRetained;
	const notEnabled = slack.connectionSettingsProps.state === "not-enabled";

	if (slack.selectionMissing) {
		return <MissingConnection workspaceSlug={slug} cleanupConnection={search.cleanupConnection} />;
	}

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

			{ready && hasConnection && slack.entry && (
				<WorkspaceConnectionStateNotice
					problem={slack.problem}
					entry={slack.entry}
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

			{hasConnection && (
				<Card>
					<CardHeader>
						<CardTitle render={<h2>Channel sync state</h2>} />
					</CardHeader>
					<CardContent>
						<WorkspaceSyncResourcesTable {...slack.syncResourcesProps} />
					</CardContent>
				</Card>
			)}

			{manageable && <WorkspaceSlackConnectionSettings {...slack.connectionSettingsProps} />}

			{/* Without Slack on this instance nobody can connect it or manage its channels. */}
			{manageable && slack.connectionSettingsProps.state !== "not-enabled" && (
				<WorkspaceSlackChannelsSettings {...slack.channelsSettingsProps} />
			)}

			{manageable && slack.optOutsProps && <SlackOptOutsCard {...slack.optOutsProps} />}

			{hasConnection && <WorkspaceJobHistoryCard {...slack.jobHistoryProps} />}
			{typeof cleanupId === "number" && (
				<WorkspaceProviderResourceCleanups
					key={`${slug}/${cleanupId}`}
					workspaceSlug={slug}
					connectionId={cleanupId}
				/>
			)}
		</PageLayout>
	);
}
