import { PlusIcon } from "lucide-react";
import type { ComponentProps, ReactNode } from "react";

import type { ConnectionChannel } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import type { RetainedReadState } from "@/runtime/tanstack-query/retained-read";

import { WorkspaceConnectionDisconnect } from "@/modules/context/connections/WorkspaceConnectionDisconnect";
import {
	WorkspaceConnectionEntries,
	type WorkspaceConnectionEntriesProps,
} from "@/modules/context/connections/WorkspaceConnectionEntries";
import {
	WorkspaceConnectionLevel,
	type WorkspaceConnectionLevelProps,
} from "@/modules/context/connections/WorkspaceConnectionLevel";
import { WorkspaceConnectionStateNotice } from "@/modules/context/connections/WorkspaceConnectionStateNotice";
import { WorkspaceSyncHistory } from "@/modules/context/connections/WorkspaceSyncHistory";
import { WorkspaceSyncStatusHeader } from "@/modules/context/connections/WorkspaceSyncStatusHeader";
import { ActivateChannelDialog } from "./ActivateChannelDialog";
import { AddChannelsDialog } from "./AddChannelsDialog";
import { channelEntry } from "./channel-entry";
import { ChannelHistorySheet } from "./ChannelHistorySheet";
import { ReadersNoticeAlert } from "./ReadersNoticeAlert";
import { needsReadersNotice, ReadersNoticeDialog } from "./ReadersNoticeDialog";
import {
	SLACK_APP_HEADING_ID,
	WorkspaceSlackConnectionSettings,
	type WorkspaceSlackConnectionSettingsProps,
} from "./WorkspaceSlackConnectionSettings";
import { WorkspaceSlackExcludedSenders } from "./WorkspaceSlackExcludedSenders";

const CHANNEL = { one: "channel", many: "channels" };

type Entries = WorkspaceConnectionEntriesProps;
type AddChannels = ComponentProps<typeof AddChannelsDialog>;
type Notice = ComponentProps<typeof ReadersNoticeDialog>;
type Activate = ComponentProps<typeof ActivateChannelDialog>;
type History = ComponentProps<typeof ChannelHistorySheet>;

export interface WorkspaceSlackConnectionProps extends Pick<
	WorkspaceConnectionLevelProps,
	"level" | "tool" | "account" | "pause"
> {
	/** The read of the connection. A failed refresh keeps the last answer on the level. */
	state: RetainedReadState;
	/** Absent until the workspace stores a connection. */
	notice?: ComponentProps<typeof WorkspaceConnectionStateNotice>;
	/** Absent while there is no connection to sync, and while the Slack app is unavailable. */
	status?: ComponentProps<typeof WorkspaceSyncStatusHeader>;
	/** The Slack app and the way to connect it. Absent while the level has nothing to manage. */
	app?: WorkspaceSlackConnectionSettingsProps;
	/** The channels that the workspace added. Absent while the app is not connected. */
	channels?: Pick<Entries, "state" | "pendingId" | "onPause" | "onResume" | "onEnd"> & {
		channels: readonly ConnectionChannel[];
		/** The channel that the removal dialog is open for. */
		endingId?: string;
		ending: NonNullable<Entries["ending"]>["state"];
		onEndingChange: Entries["onEndingChange"];
		addOpen: boolean;
		onAddOpenChange: (open: boolean) => void;
		available: AddChannels["candidates"];
		privateIds: AddChannels["privateIds"];
		onInclude: AddChannels["onInclude"];
		/** The channel that the activation dialog is open for. */
		activating?: ConnectionChannel;
		onActivatingChange: (channel: { nativeId: string } | undefined) => void;
		onActivate: Activate["onConfirm"];
		/** Whether a model serves reviews, which the activation dialog says before it starts them. */
		reviewModel: Activate["reviewModel"];
		/** The channel whose consent history is open. */
		historyChannel?: ConnectionChannel;
		history: History["history"];
		onHistoryChange: (channel: { nativeId: string } | undefined) => void;
		readersNotice: Pick<Notice, "selection" | "text" | "onOpenChange" | "onPost"> & {
			onOpen: (nativeIds: readonly string[]) => void;
		};
	};
	/** The people whose messages Hephaestus does not read. */
	excludedSenders?: ComponentProps<typeof WorkspaceSlackExcludedSenders>;
	/** The switches for conversations, as `ConnectionConversations`. Absent while the app is not connected. */
	conversations?: ReactNode;
	/** Absent until the workspace stores a connection. */
	history?: ComponentProps<typeof WorkspaceSyncHistory>;
	/** What is left to remove at the provider, as a part that renders nothing when nothing is left. */
	cleanup?: ReactNode;
}

/** The Slack app works, so it stands after what the connection reads. Anything else waits for the admin. */
function appWorks(app: WorkspaceSlackConnectionSettingsProps) {
	return (
		app.state === "connected" &&
		app.appUnavailable !== true &&
		app.problem === undefined &&
		app.scopeCheck.status !== "error" &&
		(app.scopeCheck.status !== "ready" ||
			(app.scopeCheck.accepted && app.scopeCheck.missingScopes.length === 0))
	);
}

/** The Slack workspace of a workspace: its app, its channels and the people it does not read. */
export function WorkspaceSlackConnection({
	state,
	notice,
	status,
	app,
	channels,
	excludedSenders,
	conversations,
	history,
	cleanup,
	tool,
	...level
}: WorkspaceSlackConnectionProps) {
	// `WorkspaceSlackConnectionSettings` renders nothing for an app that the operator turned off.
	// The level draws a place for each part that it gets, so it does not pass that one.
	const showsApp = app !== undefined && !(app.state === "connected" && app.appUnavailable === true);
	const unnoticed = channels?.channels.filter(needsReadersNotice) ?? [];
	const refreshFailure = state.status === "ready" ? state.refreshFailure : undefined;
	const disconnect =
		app?.state === "connected" && app.disconnectTarget ? (
			<WorkspaceConnectionDisconnect
				kind="SLACK"
				target={app.disconnectTarget}
				disconnectEffects={app.disconnectEffects}
				onDisconnect={app.onDisconnect}
				pending={app.disconnectPending}
				disabled={app.reconnectPending}
				focusAfterId={SLACK_APP_HEADING_ID}
			/>
		) : undefined;
	return (
		<WorkspaceConnectionLevel
			{...level}
			tool={tool}
			loading={state.status === "loading"}
			notice={
				(state.status === "error" || refreshFailure !== undefined || notice !== undefined) && (
					<>
						{state.status === "error" && (
							<QueryErrorAlert title={`Couldn’t load the ${tool.name} connection`} {...state} />
						)}
						{refreshFailure !== undefined && (
							<QueryErrorAlert
								title={`Couldn’t refresh the ${tool.name} connection`}
								{...refreshFailure}
							/>
						)}
						{notice && <WorkspaceConnectionStateNotice {...notice} />}
					</>
				)
			}
			status={
				state.status === "loading" ? (
					<LoadingRegion label={`Loading the ${tool.name} connection…`}>
						<Skeleton className="h-5 w-56" />
					</LoadingRegion>
				) : (
					status && <WorkspaceSyncStatusHeader {...status} />
				)
			}
			reads={
				(channels !== undefined || excludedSenders !== undefined) && (
					<>
						{channels && (
							<div className="space-y-4">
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
									tool={tool.name}
									state={channels.state}
									entries={channels.channels.map(channelEntry)}
									add={
										<Button
											variant="outline"
											size="sm"
											onClick={() => channels.onAddOpenChange(true)}
										>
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
									reviewModel={channels.reviewModel}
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
							</div>
						)}
						{excludedSenders && <WorkspaceSlackExcludedSenders {...excludedSenders} />}
					</>
				)
			}
			writes={conversations}
			access={showsApp && <WorkspaceSlackConnectionSettings {...app} />}
			accessFirst={showsApp && !appWorks(app)}
			history={history && <WorkspaceSyncHistory {...history} />}
			end={disconnect}
			cleanup={cleanup}
		/>
	);
}
