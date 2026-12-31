import { PlusIcon, UsersIcon } from "lucide-react";
import { type ReactNode, useState } from "react";
import { setupSource, slackRegistrationName } from "@/areas/connections/lib/settings";
import { ItemScope } from "@/integrations/items/ItemReference";
import { useScopeGlyph } from "@/integrations/registry";

import type { SlackChannelCandidate, SlackMonitoredChannel } from "@/api/types.gen";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertAction, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import {
	Card,
	CardAction,
	CardContent,
	CardDescription,
	CardHeader,
	CardTitle,
} from "@/components/ui/card";
import {
	TableSkeleton,
	Table,
	TableBody,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import type { RetainedReadState } from "@/runtime/tanstack-query/retained-read";

import { ActivateChannelDialog } from "./slack-channels/ActivateChannelDialog";
import { AddChannelDialog, type AddChannelDialogProps } from "./slack-channels/AddChannelDialog";
import { type ChannelHistory, ChannelHistorySheet } from "./slack-channels/ChannelHistorySheet";
import type { SlackConsentTarget } from "./slack-channels/consent-terms";
import {
	needsReadersNotice,
	ReadersNoticeDialog,
	type ReadersNoticeText,
} from "./slack-channels/ReadersNoticeDialog";
import { RemoveChannelAlertDialog } from "./slack-channels/RemoveChannelAlertDialog";
import { SlackChannelRow } from "./slack-channels/SlackChannelRow";
import { swallow } from "./swallow";

/** Takes focus when a removed channel takes its row. */
const CHANNELS_HEADING_ID = "slack-channels-heading";

/** Shared by the loading and loaded states so the header doesn't materialise on resolve. */
function ChannelsTableHeader() {
	return (
		<TableHeader>
			<TableRow>
				<TableHead>Channel</TableHead>
				<TableHead>Status</TableHead>
				<TableHead>Announced</TableHead>
				<TableHead className="w-0 text-right">
					<span className="sr-only">Actions</span>
				</TableHead>
			</TableRow>
		</TableHeader>
	);
}

export interface WorkspaceSlackChannelsSettingsProps {
	/** Whether the workspace has an installed Slack app. Without one, the section is discoverable
	 * but inert: it explains what monitoring does and points at the connect card above. */
	hasSlackConnection: boolean;
	channels: SlackMonitoredChannel[];
	channelCandidates: readonly SlackChannelCandidate[];
	state: RetainedReadState;
	/** The channels Slack lists for the picker are still loading. */
	candidatesLoading?: boolean;
	/** The channels Slack lists for the picker could not be read; a pasted reference still works. */
	candidatesFailure?: AddChannelDialogProps["candidatesFailure"];
	/** Allow-list a new channel (lands PENDING). Resolves on success, rejects to keep the dialog open. */
	onRegisterChannel: (input: {
		slackChannelId: string;
		channelName?: string;
	}) => Promise<void> | void;
	/** Drive activate / pause / resume via the target consent state (ACTIVE / PAUSED / REVOKED only). */
	onUpdateConsent: (input: {
		slackChannelId: string;
		consentState: SlackConsentTarget;
		reason?: string;
	}) => Promise<void> | void;
	/** Terminal revoke + erase. Resolves on success, rejects to keep the dialog open. */
	onRemoveChannel: (input: { slackChannelId: string; reason?: string }) => Promise<void> | void;
	/** The notice about who can read a channel: the channels its dialog is open for, and its words. */
	readersNotice: {
		selection: readonly string[] | null;
		text: ReadersNoticeText;
		onOpen: (slackChannelIds: readonly string[]) => void;
		onOpenChange: (open: boolean) => void;
		onPost: (slackChannelIds: readonly string[]) => Promise<void> | void;
	};
	/** The consent history of the channel whose sheet is open, or was last open. */
	consentHistory: ChannelHistory;
	/** A channel's consent history sheet opens or closes. The route reads it while it is open. */
	onHistoryOpenChange: (slackChannelId: string, open: boolean) => void;
}

/** One open of a channel dialog. Every open is a new object, even for the same channel. */
interface ChannelDialogOpen {
	slackChannelId: string;
	open: boolean;
}

/**
 * A channel dialog's lifetime. The channel is read from the current list: when it leaves the list,
 * as a refused read clears it, the dialog unmounts at once instead of showing the channel through
 * an exit, and its draft and pending request go with it. A later read does not reopen it, and a
 * close from an earlier open, such as that request's answer, cannot close a later one.
 */
function useChannelDialog(channels: readonly SlackMonitoredChannel[]) {
	const [current, setCurrent] = useState<ChannelDialogOpen | null>(null);
	const channel = channels.find((c) => c.slackChannelId === current?.slackChannelId) ?? null;
	if (current !== null && channel === null) {
		setCurrent(null);
	}
	const open = (next: SlackMonitoredChannel) => {
		setCurrent({ slackChannelId: next.slackChannelId, open: true });
	};
	const dialog =
		current === null || channel === null
			? null
			: {
					// A closed dialog stays mounted, so its exit can play.
					channel: current.open ? channel : null,
					onOpenChange: (next: boolean) => {
						if (!next) {
							setCurrent((latest) => (latest === current ? { ...current, open: false } : latest));
						}
					},
				};
	return { open, dialog };
}

/**
 * Admin surface to allow-list Slack channels and drive their per-channel consent lifecycle
 * (PENDING → ACTIVE ⇄ PAUSED → REVOKED + erase). Pure: all data + mutations live in the route
 * container.
 */

export function WorkspaceSlackChannelsSettings({
	hasSlackConnection,
	channels,
	channelCandidates,
	state,
	candidatesLoading = false,
	candidatesFailure,
	onRegisterChannel,
	onUpdateConsent,
	onRemoveChannel,
	readersNotice,
	consentHistory,
	onHistoryOpenChange,
}: WorkspaceSlackChannelsSettingsProps) {
	const [addOpen, setAddOpen] = useState(false);
	const unnoticed = channels.filter(needsReadersNotice);
	const activate = useChannelDialog(channels);
	const remove = useChannelDialog(channels);
	const history = useChannelDialog(channels);

	return (
		<>
			<Card>
				<CardHeader>
					<CardTitle
						id={CHANNELS_HEADING_ID}
						tabIndex={-1}
						render={<h2>Slack channel monitoring</h2>}
					/>
					<CardDescription>
						Hephaestus reads the messages in monitored channels, including{" "}
						<strong>recent ones from before activation</strong>, and uses AI to record practice
						observations. The observations go to each author’s private Practices page,{" "}
						<strong>never into the channel</strong>. Each monitored channel gets a{" "}
						<strong>visible announcement</strong> in the channel, and any member can{" "}
						<strong>opt out</strong> from the app’s Home tab. Removing a channel{" "}
						<strong>permanently erases</strong> the messages collected from it, and the observations
						and feedback that came from them.
					</CardDescription>
					{hasSlackConnection && (
						<CardAction>
							<Button size="sm" onClick={() => setAddOpen(true)}>
								<PlusIcon className="size-4" />
								Add channel
							</Button>
						</CardAction>
					)}
				</CardHeader>

				<CardContent className="space-y-4">
					{hasSlackConnection && (
						<p className="text-sm text-muted-foreground">
							You can also invite Hephaestus from Slack. In the channel, run{" "}
							<code className="rounded bg-muted px-1 py-0.5">/invite @Hephaestus</code>. It appears
							here as <strong>Not started</strong> until an admin activates monitoring.
						</p>
					)}

					<ChannelsContent
						hasSlackConnection={hasSlackConnection}
						state={state}
						hasChannels={channels.length > 0}
						onAddChannel={() => setAddOpen(true)}
					>
						{unnoticed.length > 0 && (
							<Alert>
								<UsersIcon />
								<AlertTitle>
									{unnoticed.length === 1
										? "1 channel needs a thread access notice"
										: `${unnoticed.length} channels need a thread access notice`}
								</AlertTitle>
								<AlertDescription>
									Until Slack confirms the post, only people who posted in a thread can read it in
									Hephaestus.
								</AlertDescription>
								<AlertAction>
									<Button
										size="sm"
										variant="outline"
										onClick={() =>
											readersNotice.onOpen(unnoticed.map((channel) => channel.slackChannelId))
										}
									>
										Post notice…
									</Button>
								</AlertAction>
							</Alert>
						)}
						<ItemScope items={channels.map((channel) => channel.reference)}>
							<Table aria-label="Slack channels">
								<ChannelsTableHeader />
								<TableBody>
									{channels.map((channel) => (
										<SlackChannelRow
											key={channel.slackChannelId}
											channel={channel}
											onActivate={activate.open}
											onPause={(c) =>
												swallow(
													onUpdateConsent({
														slackChannelId: c.slackChannelId,
														consentState: "PAUSED",
													}),
												)
											}
											onResume={(c) =>
												swallow(
													onUpdateConsent({
														slackChannelId: c.slackChannelId,
														consentState: "ACTIVE",
													}),
												)
											}
											onRemove={remove.open}
											onSetUpAgain={(c) =>
												swallow(
													onRegisterChannel({
														slackChannelId: c.slackChannelId,
														channelName: slackRegistrationName(c),
													}),
												)
											}
											onPostReadersNotice={(c) => readersNotice.onOpen([c.slackChannelId])}
											onViewHistory={(viewed) => {
												history.open(viewed);
												onHistoryOpenChange(viewed.slackChannelId, true);
											}}
										/>
									))}
								</TableBody>
							</Table>
						</ItemScope>
					</ChannelsContent>
				</CardContent>
			</Card>

			<AddChannelDialog
				open={addOpen}
				onOpenChange={setAddOpen}
				candidates={channelCandidates}
				candidatesLoading={candidatesLoading}
				candidatesFailure={candidatesFailure}
				onSubmit={onRegisterChannel}
			/>

			{activate.dialog && (
				<ActivateChannelDialog
					channel={activate.dialog.channel}
					onOpenChange={activate.dialog.onOpenChange}
					onConfirm={async (c) =>
						onUpdateConsent({ slackChannelId: c.slackChannelId, consentState: "ACTIVE" })
					}
				/>
			)}

			{remove.dialog && (
				<RemoveChannelAlertDialog
					channel={remove.dialog.channel}
					onOpenChange={remove.dialog.onOpenChange}
					onConfirm={onRemoveChannel}
					removedFocusId={CHANNELS_HEADING_ID}
				/>
			)}

			<ReadersNoticeDialog
				selection={unnoticed.length > 0 ? readersNotice.selection : null}
				channels={unnoticed}
				text={readersNotice.text}
				onOpenChange={readersNotice.onOpenChange}
				onPost={readersNotice.onPost}
			/>

			{history.dialog && (
				<ChannelHistorySheet
					channel={history.dialog.channel}
					history={consentHistory}
					onOpenChange={(open) => {
						const shown = history.dialog?.channel;
						history.dialog?.onOpenChange(open);
						if (!open && shown) {
							onHistoryOpenChange(shown.slackChannelId, false);
						}
					}}
				/>
			)}
		</>
	);
}

function ChannelsContent({
	hasSlackConnection,
	state,
	hasChannels,
	onAddChannel,
	children,
}: Pick<WorkspaceSlackChannelsSettingsProps, "hasSlackConnection" | "state"> & {
	hasChannels: boolean;
	onAddChannel: () => void;
	children: ReactNode;
}): ReactNode {
	const ChannelIcon = useScopeGlyph("SLACK");
	if (!hasSlackConnection) {
		const SlackMark = setupSource("SLACK").mark;
		return (
			<EmptyState
				variant="plain"
				icon={SlackMark && <SlackMark aria-hidden />}
				title="Connect Slack to monitor channels"
				description="Channel monitoring needs an installed Slack app. Connect a Slack workspace in the Slack integration card above, then add the channels that Hephaestus should read."
			/>
		);
	}
	if (state.status === "loading") {
		return (
			<Table aria-busy aria-label="Slack channels">
				<ChannelsTableHeader />
				<TableSkeleton columns={["w-32", "w-16", "w-12", "w-20", null]} rows={3} />
			</Table>
		);
	}
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="Couldn’t load the monitored channels"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	const { refreshFailure } = state;
	const refreshAlert = refreshFailure !== undefined && (
		<QueryErrorAlert title="The monitored channels may be out of date" {...refreshFailure} />
	);
	if (!hasChannels) {
		return (
			<>
				{refreshAlert}
				<EmptyState
					variant="plain"
					icon={<ChannelIcon aria-hidden />}
					title="No channels monitored yet"
					description="Add a Slack channel so that Hephaestus reviews its conversations. Their authors see the observations on their Practices page, not in the channel. Monitoring begins only when you activate the channel."
					action={
						<Button size="sm" onClick={onAddChannel}>
							<PlusIcon className="size-4" />
							Add channel
						</Button>
					}
				/>
			</>
		);
	}
	return (
		<>
			{refreshAlert}
			{children}
		</>
	);
}
