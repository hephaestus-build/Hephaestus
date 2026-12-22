import { createFileRoute } from "@tanstack/react-router";
import { useEffect } from "react";
import { z } from "zod";
import { hasText } from "@/lib/text";
import { toast } from "@/lib/toast";
import { WorkspaceProviderResourceCleanups } from "@/routes/_authenticated/-provider-resource-cleanup";

import { WorkspaceConnectionStateNotice } from "@/areas/connections/admin/integrations/WorkspaceConnectionStateNotice";
import { WorkspaceIntegrationCardHeading } from "@/areas/connections/admin/integrations/WorkspaceIntegrationCardHeading";
import { WorkspaceJobHistoryCard } from "@/areas/connections/admin/integrations/WorkspaceJobHistoryCard";
import { WorkspaceSlackChannelsSettings } from "@/areas/connections/admin/integrations/WorkspaceSlackChannelsSettings";
import { WorkspaceSlackConnectionSettings } from "@/areas/connections/admin/integrations/WorkspaceSlackConnectionSettings";
import { WorkspaceSyncResourcesTable } from "@/areas/connections/admin/integrations/WorkspaceSyncResourcesTable";
import { WorkspaceSyncStatusHeader } from "@/areas/connections/admin/integrations/WorkspaceSyncStatusHeader";
import { useSlackIntegration } from "@/areas/connections/hooks/use-slack-integration";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { SlackIcon } from "@/components/icons/brand";
import { PageHeader } from "@/components/layout/PageHeader";
import { PageLayout } from "@/components/layout/PageLayout";
import { Card, CardContent, CardHeader } from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";
import { workspaceAdminHead } from "@/lib/page-title";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/integrations/slack")({
	head: workspaceAdminHead("Slack"),
	validateSearch: z.object({
		cleanupConnection: z.number().int().positive().optional().catch(undefined),
		status: z.enum(["success", "error"]).optional().catch(undefined),
		reason: z.string().optional().catch(undefined),
		description: z.string().optional().catch(undefined),
	}),
	remountDeps: ({ params }) => params.workspaceSlug,
	component: SlackIntegrationPage,
});

function SlackIntegrationPage() {
	const { workspaceSlug: slug } = Route.useParams();
	const { status, reason, description, cleanupConnection } = Route.useSearch();
	const navigate = Route.useNavigate();
	useEffect(() => {
		if (status === undefined) {
			return;
		}
		if (status === "success") {
			toast.success("Slack workspace connected", { id: "slack-connect-result" });
		} else {
			toast.error("We could not connect Slack", {
				id: "slack-connect-result",
				description: hasText(description) ? description : reason,
			});
		}
		void navigate({ search: { cleanupConnection }, replace: true, resetScroll: false });
	}, [status, reason, description, cleanupConnection, navigate]);
	const slack = useSlackIntegration(slug);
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
				icon={<SlackIcon className="size-6" />}
				title="Slack"
				description="Connection, monitored channels and sync activity for this workspace’s Slack app."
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

			{hasConnection && (
				<Card>
					<CardHeader>
						<WorkspaceIntegrationCardHeading>Channel sync state</WorkspaceIntegrationCardHeading>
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
