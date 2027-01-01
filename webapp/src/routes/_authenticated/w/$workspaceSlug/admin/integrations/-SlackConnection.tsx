import { useQuery } from "@tanstack/react-query";
import { PlusIcon } from "lucide-react";
import { listModelAssignmentsOptions } from "@/api/@tanstack/react-query.gen";
import { reviewModelServes } from "@/components/practice-vocabulary/review-readiness";

import { WorkspaceProviderResourceCleanups } from "@/routes/_authenticated/-provider-resource-cleanup";

import { connectionName } from "@/areas/connections/admin/integrations/connection-name";
import { ActivateChannelDialog } from "@/areas/connections/admin/integrations/slack-channels/ActivateChannelDialog";
import { AddChannelsDialog } from "@/areas/connections/admin/integrations/slack-channels/AddChannelsDialog";
import { channelEntry } from "@/areas/connections/admin/integrations/slack-channels/channel-entry";
import { ChannelHistorySheet } from "@/areas/connections/admin/integrations/slack-channels/ChannelHistorySheet";
import { ReadersNoticeAlert } from "@/areas/connections/admin/integrations/slack-channels/ReadersNoticeAlert";
import {
	needsReadersNotice,
	ReadersNoticeDialog,
} from "@/areas/connections/admin/integrations/slack-channels/ReadersNoticeDialog";
import { SlackOptOutsCard } from "@/areas/connections/admin/integrations/SlackOptOutsCard";
import { WorkspaceConnectionEntries } from "@/areas/connections/admin/integrations/WorkspaceConnectionEntries";
import { WorkspaceConnectionStateNotice } from "@/areas/connections/admin/integrations/WorkspaceConnectionStateNotice";
import { WorkspaceJobHistoryCard } from "@/areas/connections/admin/integrations/WorkspaceJobHistoryCard";
import { WorkspaceSlackConnectionSettings } from "@/areas/connections/admin/integrations/WorkspaceSlackConnectionSettings";
import { WorkspaceSyncStatusHeader } from "@/areas/connections/admin/integrations/WorkspaceSyncStatusHeader";
import { useSlackIntegration } from "@/areas/connections/hooks/use-slack-integration";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { DrawerBody } from "@/components/ui/drawer";
import { Skeleton } from "@/components/ui/skeleton";

import { MissingConnection } from "./-MissingConnection";
import type { ConnectionLevelProps } from "./-RepositoryConnection";

const CHANNEL = { one: "channel", many: "channels" };

function useReviewModel(workspaceSlug: string, enabled: boolean) {
	const models = useQuery({ ...listModelAssignmentsOptions({ path: { workspaceSlug } }), enabled });
	if (models.isError) {
		return "unknown";
	}
	if (models.isPending) {
		return "loading";
	}
	return reviewModelServes(models.data) ? "ready" : "missing";
}

export function SlackConnection({
	workspaceSlug: slug,
	connectionId,
	name,
	header,
}: ConnectionLevelProps) {
	const slack = useSlackIntegration(slug, { connectionId });
	const { channels } = slack;
	const reviewModel = useReviewModel(slug, channels.activating != null);
	const unnoticed = channels.channels.filter(needsReadersNotice);
	const cleanupId = slack.cleanupConnectionId ?? connectionId;
	const { hasConnection } = slack;
	const ready = !slack.isLoading && !slack.loadError;
	// A failed refresh that kept the connection leaves its management, and the drafts and pending
	// requests open in it, mounted beside the failure.
	const manageable = ready || slack.connectionRetained;
	const app = slack.connectionSettingsProps;
	const notEnabled = app.state === "not-enabled";
	// An installed app that works is managed last. Anything else is the next step, so it stands first.
	const appWorks =
		app.state === "connected" &&
		app.appUnavailable !== true &&
		app.problem === undefined &&
		(app.scopeCheck.status !== "ready" ||
			(app.scopeCheck.accepted && app.scopeCheck.missingScopes.length === 0)) &&
		app.scopeCheck.status !== "error";
	const appCard = manageable && <WorkspaceSlackConnectionSettings {...app} />;

	if (slack.selectionMissing) {
		return <MissingConnection workspaceSlug={slug} connectionId={connectionId} header={header} />;
	}

	return (
		<>
			<LevelHeader
				{...header}
				current={name}
				title={slack.entry?.connectionId !== undefined && connectionName(slack.entry.reference)}
			/>
			<DrawerBody className="space-y-6">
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

				{ready && hasConnection && slack.entry?.noActionReason !== "APP_UNAVAILABLE" && (
					<WorkspaceSyncStatusHeader
						label={name}
						notEnabled={notEnabled}
						{...slack.syncStatusHeaderProps}
					/>
				)}

				{!appWorks && appCard}

				{manageable && channels.enabled && (
					<>
						{unnoticed.length > 0 && (
							<ReadersNoticeAlert
								count={unnoticed.length}
								onPost={() =>
									channels.readersNotice.onOpen(unnoticed.map((channel) => channel.nativeId))
								}
							/>
						)}
						<WorkspaceConnectionEntries
							noun={CHANNEL}
							tool={name}
							state={channels.state}
							entries={channels.channels.map(channelEntry)}
							add={
								<Button size="sm" onClick={() => channels.onAddOpenChange(true)}>
									<PlusIcon data-icon="inline-start" />
									Add channels
								</Button>
							}
							pendingId={channels.pendingId}
							onPause={channels.onPause}
							onResume={channels.onResume}
							onActivate={channels.onActivatingChange}
							onViewHistory={channels.onHistoryChange}
							ending={
								channels.endingId === undefined
									? undefined
									: { nativeId: channels.endingId, state: channels.ending }
							}
							onEndingChange={channels.onEndingChange}
							onEnd={channels.onEnd}
						/>
						<AddChannelsDialog
							candidates={channels.available}
							privateIds={channels.privateIds}
							open={channels.addOpen}
							onOpenChange={channels.onAddOpenChange}
							onInclude={channels.onInclude}
						/>
						<ReadersNoticeDialog
							selection={unnoticed.length > 0 ? channels.readersNotice.selection : null}
							channels={unnoticed}
							text={channels.readersNotice.text}
							onOpenChange={channels.readersNotice.onOpenChange}
							onPost={channels.readersNotice.onPost}
						/>
						<ActivateChannelDialog
							channel={channels.activating ?? null}
							reviewModel={reviewModel}
							onOpenChange={(open) => {
								if (!open) {
									channels.onActivatingChange(undefined);
								}
							}}
							onConfirm={channels.onActivate}
						/>
						<ChannelHistorySheet
							channel={channels.historyChannel ?? null}
							history={channels.history}
							onOpenChange={(open) => {
								if (!open) {
									channels.onHistoryChange(undefined);
								}
							}}
						/>
					</>
				)}

				{manageable && slack.optOutsProps && <SlackOptOutsCard {...slack.optOutsProps} />}

				{hasConnection && <WorkspaceJobHistoryCard {...slack.jobHistoryProps} />}
				{appWorks && appCard}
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
