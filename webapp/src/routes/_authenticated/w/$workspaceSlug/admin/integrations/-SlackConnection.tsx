import { WorkspaceProviderResourceCleanups } from "@/routes/_authenticated/-provider-resource-cleanup";

import { SlackOptOutsCard } from "@/areas/connections/admin/integrations/SlackOptOutsCard";
import { WorkspaceConnectionStateNotice } from "@/areas/connections/admin/integrations/WorkspaceConnectionStateNotice";
import { WorkspaceJobHistoryCard } from "@/areas/connections/admin/integrations/WorkspaceJobHistoryCard";
import { WorkspaceSlackChannelsSettings } from "@/areas/connections/admin/integrations/WorkspaceSlackChannelsSettings";
import { WorkspaceSlackConnectionSettings } from "@/areas/connections/admin/integrations/WorkspaceSlackConnectionSettings";
import { WorkspaceSyncResourcesTable } from "@/areas/connections/admin/integrations/WorkspaceSyncResourcesTable";
import { WorkspaceSyncStatusHeader } from "@/areas/connections/admin/integrations/WorkspaceSyncStatusHeader";
import { useSlackIntegration } from "@/areas/connections/hooks/use-slack-integration";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { DrawerBody } from "@/components/ui/drawer";
import { Skeleton } from "@/components/ui/skeleton";
import { ItemReference } from "@/integrations/items/ItemReference";

import { MissingConnection } from "./-MissingConnection";
import type { ConnectionLevelProps } from "./-RepositoryConnection";

export function SlackConnection({
	workspaceSlug: slug,
	connectionId,
	name,
	header,
}: ConnectionLevelProps) {
	const slack = useSlackIntegration(slug, { connectionId });
	const cleanupId = slack.cleanupConnectionId ?? connectionId;
	const { hasConnection } = slack;
	const ready = !slack.isLoading && !slack.loadError;
	// A failed refresh that kept the connection leaves its management, and the drafts and pending
	// requests open in it, mounted beside the failure.
	const manageable = ready || slack.connectionRetained;
	const notEnabled = slack.connectionSettingsProps.state === "not-enabled";

	if (slack.selectionMissing) {
		return <MissingConnection workspaceSlug={slug} connectionId={connectionId} header={header} />;
	}

	return (
		<>
			<LevelHeader
				{...header}
				current={name}
				title={
					slack.entry?.connectionId !== undefined && (
						<ItemReference to={slack.entry.reference} level="placed" interactive={false} />
					)
				}
			/>
			<DrawerBody className="flex flex-col gap-6">
				{slack.isLoading && <Skeleton className="h-48 w-full" />}

				{slack.loadFailure !== undefined && (
					<QueryErrorAlert
						title={
							slack.connectionRetained
								? `Couldn’t refresh the ${name} connection`
								: `Couldn’t load the ${name} connection`
						}
						{...slack.loadFailure}
					/>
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
						label={name}
						notEnabled={notEnabled}
						{...slack.syncStatusHeaderProps}
					/>
				)}

				{hasConnection && (
					<Card>
						<CardHeader>
							<CardTitle render={<h2>Channel sync status</h2>} />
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
			</DrawerBody>
		</>
	);
}
