import { type ReactNode, useState } from "react";
import type { PanelState } from "@/lib/panel-state";

import type { WorkspaceSlackPreferences } from "@/api/types.gen";
import { ConfirmDialogContent } from "@/components/patterns/forms/ConfirmDialog";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertAction, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { AlertDialog } from "@/components/ui/alert-dialog";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { providerGrammar } from "@/domain/items/grammar";
import { hasText } from "@/lib/text";

import {
	SettingSkeleton,
	SettingsGroup,
	SettingsRow,
	SettingSwitch,
} from "@/modules/platform/navigation/shared/SettingsGroup";
import { SlackDirectMessagesField } from "./SlackDirectMessagesField";

const SlackMark = providerGrammar({ kinds: [] }).source({ provider: "SLACK" }).mark;

export interface SlackPreferencesSectionProps {
	/** What Search calls these settings. */
	title: string;
	workspaces: WorkspaceSlackPreferences[];
	isSlackLinked: boolean;
	canConnectSlack: boolean;
	onConnectSlack: () => void;
	onToggleChannelMessages: (
		workspaceSlug: string,
		channelMessagesAllowed: boolean,
		bindingRevision?: string,
	) => void;
	/** The workspaces whose own write is still out, each one's switch held until it finishes. */
	updatingWorkspaceSlugs?: ReadonlySet<string>;
	/** The workspaces whose last choice was rejected because Slack changed. The person chooses again. */
	changedWorkspaceSlugs?: ReadonlySet<string>;
	onToggleDirectMessages: (
		workspaceSlug: string,
		allowed: boolean,
		bindingRevision?: string,
	) => void;
	/** Each workspace waits for its own change. */
	directMessagesPendingSlugs?: ReadonlySet<string>;
	/** Why the last change did not apply. */
	directMessagesErrors?: ReadonlyMap<string, unknown>;
	/** Failed refreshes keep cached rows so the reader can still withdraw access. */
	state: PanelState<{ pending: boolean; onReload: () => void }>;
}

const NO_WORKSPACES: ReadonlySet<string> = new Set();
const NO_ERRORS: ReadonlyMap<string, unknown> = new Map();

export function SlackPreferencesSection({
	title,
	workspaces,
	isSlackLinked,
	canConnectSlack,
	onConnectSlack,
	onToggleChannelMessages,
	updatingWorkspaceSlugs = NO_WORKSPACES,
	onToggleDirectMessages,
	directMessagesPendingSlugs = NO_WORKSPACES,
	directMessagesErrors = NO_ERRORS,
	changedWorkspaceSlugs = NO_WORKSPACES,
	state,
}: SlackPreferencesSectionProps) {
	const rows = workspaces.map((workspace) => {
		const { removed, slackAccountConnected, bindingRevision } = workspace;
		const canAllow =
			!removed && slackAccountConnected && hasText(bindingRevision) && state.status === "ready";
		// Whatever happened to the connection, a grant that is left can be withdrawn.
		const directMessages = (workspace.directMessagesAllowed ||
			(!removed && slackAccountConnected)) && (
			<SlackDirectMessagesField
				slackWorkspaceName={workspace.slackTeamName ?? workspace.slackTeamId}
				allowed={workspace.directMessagesAllowed}
				canAllow={canAllow}
				pending={directMessagesPendingSlugs.has(workspace.workspaceSlug)}
				error={directMessagesErrors.get(workspace.workspaceSlug)}
				onChange={(allowed) =>
					onToggleDirectMessages(
						workspace.workspaceSlug,
						allowed,
						allowed ? bindingRevision : undefined,
					)
				}
			/>
		);
		return (
			<WorkspacePreferenceRow
				key={workspace.workspaceSlug}
				workspace={workspace}
				canAllow={canAllow}
				changed={changedWorkspaceSlugs.has(workspace.workspaceSlug)}
				// A failed read has its own Retry above the rows.
				reload={state.status === "ready" ? state : undefined}
				update={{
					pending: updatingWorkspaceSlugs.has(workspace.workspaceSlug),
					onToggle: onToggleChannelMessages,
				}}
				directMessagesPending={directMessagesPendingSlugs.has(workspace.workspaceSlug)}
				directMessages={directMessages}
			/>
		);
	});

	// A rejected choice can lose its row when the list refreshes.
	const listed = new Set(workspaces.map(({ workspaceSlug }) => workspaceSlug));
	const lostItsPlace =
		state.status !== "loading" && [...changedWorkspaceSlugs].some((slug) => !listed.has(slug));

	let connection: ReactNode;
	if (state.status !== "loading" && !(state.status === "error" && rows.length === 0)) {
		if (!isSlackLinked) {
			connection = (
				<SettingsRow
					media={SlackMark && <SlackMark aria-hidden />}
					label="Slack is not connected"
					description={
						rows.length > 0
							? "You can still turn this setting off. Reconnect Slack to turn it on."
							: "Connect Slack to choose whether Hephaestus can use your channel messages."
					}
				>
					{canConnectSlack ? (
						<Button variant="outline" size="sm" onClick={onConnectSlack}>
							Connect Slack
						</Button>
					) : (
						<Badge variant="secondary">Not available</Badge>
					)}
				</SettingsRow>
			);
		} else if (rows.length === 0) {
			connection = (
				<SettingsRow
					media={SlackMark && <SlackMark aria-hidden />}
					label="Slack is connected"
					description="This Slack workspace is not connected to any of your Hephaestus workspaces."
				/>
			);
		}
	}

	return (
		<SettingsGroup
			id="slack"
			title={title}
			description={
				rows.length > 0 &&
				"Hephaestus reviews what you write in monitored channels. It uses your messages in reviews and answers for you and for people who can read the thread in Hephaestus. A workspace admin must have access to the thread to try a practice on it and read the quoted messages."
			}
			aria-busy={state.status === "loading"}
			notice={
				<>
					{lostItsPlace && (
						<Alert urgent>
							<AlertTitle>Your change was not saved. Check your Slack connection.</AlertTitle>
						</Alert>
					)}
					{state.status === "error" && (
						<QueryErrorAlert
							title={
								rows.length > 0
									? "We could not refresh your Slack preferences"
									: "We could not load your Slack preferences"
							}
							{...state}
						/>
					)}
				</>
			}
		>
			{state.status === "loading" ? (
				<SettingSkeleton />
			) : (
				<>
					{connection}
					{rows}
				</>
			)}
		</SettingsGroup>
	);
}

interface WorkspacePreferenceRowProps {
	workspace: WorkspaceSlackPreferences;
	update: { pending: boolean; onToggle: SlackPreferencesSectionProps["onToggleChannelMessages"] };
	directMessagesPending: boolean;
	canAllow: boolean;
	changed: boolean;
	reload?: Extract<SlackPreferencesSectionProps["state"], { status: "ready" }>;
	/** The workspace's direct-messages field, below its channel-message preference. */
	directMessages: ReactNode;
}

function WorkspacePreferenceRow({
	workspace,
	update,
	directMessagesPending,
	canAllow,
	changed,
	reload,
	directMessages,
}: WorkspacePreferenceRowProps) {
	const channelMessagesAllowed = workspace.channelMessagesAllowed ?? true;
	// After a Slack disconnect, or a removal of the app, the person can still turn message use off, but not on.
	const allowRefused = !canAllow && !channelMessagesAllowed;
	// A removed app has no connection to verify, so a reload cannot help there.
	const unverified =
		!workspace.removed && workspace.slackAccountConnected && !hasText(workspace.bindingRevision);
	// The workspace's own write ends with a read, which can still verify the connection.
	const settling = update.pending || directMessagesPending;
	const refusal = allowRefused && !(unverified && settling) ? refusalText(workspace) : undefined;

	// Turning the toggle OFF *deletes* already-collected channel messages — irreversible, so it is
	// confirmed. Turning it ON only starts collecting from now on, so it stays instant.
	const [confirmingOff, setConfirmingOff] = useState(false);

	const handleChange = (allowed: boolean) => {
		if (allowed) {
			if (canAllow && hasText(workspace.bindingRevision)) {
				update.onToggle(workspace.workspaceSlug, true, workspace.bindingRevision);
			}
			return;
		}
		setConfirmingOff(true);
	};

	return (
		<div
			role="group"
			aria-label={`${workspace.workspaceName} Slack preferences`}
			className="divide-y [&>:not(:first-child)]:pt-3 [&>:not(:last-child)]:pb-3"
		>
			<SettingSwitch
				label={workspace.workspaceName}
				aria-label={`Use your channel messages in ${workspace.workspaceName}`}
				badge={
					<>
						{workspace.removed && <Badge variant="outline">Slack removed</Badge>}
						{!workspace.slackAccountConnected && (
							<Badge variant="outline">Slack not connected</Badge>
						)}
					</>
				}
				description={
					<>
						<p>
							{workspace.slackTeamName ?? workspace.slackTeamId} in Slack ·{" "}
							{channelCountText(workspace.activeMonitoredChannelCount)}
						</p>
						{refusal !== undefined && <p>{refusal}</p>}
					</>
				}
				checked={channelMessagesAllowed}
				onChange={handleChange}
				// Read-only and pending, not disabled: a confirmed turn-off gives focus back to this switch.
				readOnly={allowRefused}
				pending={update.pending}
				data-agent-hidden
				data-agent-confirm={`Allows or stops the use of your Slack channel messages in ${workspace.workspaceName}. Turning it off deletes the messages already collected from you in this workspace, and the Checks and feedback that came from them and are only about you.`}
			/>

			{(changed || (unverified && !settling)) && (
				<Alert urgent={changed}>
					<AlertTitle>
						{changed ? "Your Slack change was not saved" : "Check your Slack connection"}
					</AlertTitle>
					<AlertDescription>
						{unverified
							? "You can still turn settings off. Reload your preferences before turning them on."
							: "Check the Slack workspace and your preferences, then choose again."}
					</AlertDescription>
					{unverified && reload && (
						<AlertAction>
							<Button
								variant="outline"
								size="sm"
								pending={reload.pending}
								onClick={reload.onReload}
							>
								{reload.pending ? "Reloading…" : "Reload preferences"}
							</Button>
						</AlertAction>
					)}
				</Alert>
			)}

			{directMessages}

			<AlertDialog open={confirmingOff} onOpenChange={setConfirmingOff}>
				<ConfirmDialogContent
					title="Stop using your channel messages?"
					description={
						<>
							Hephaestus will stop reading your messages in monitored channels of{" "}
							{workspace.workspaceName}. It will{" "}
							<strong>
								permanently delete the messages already collected from you in this workspace, and
								the Checks and feedback that came from them and are only about you
							</strong>
							. Checks that are also about somebody else can stay, without your name. Your messages
							in Slack itself are untouched. You cannot undo this.
						</>
					}
					confirmLabel="Stop using and delete"
					confirmVariant="destructive"
					pending={update.pending}
					onConfirm={() => update.onToggle(workspace.workspaceSlug, false)}
				/>
			</AlertDialog>
		</div>
	);
}

/** Who can make it possible again to allow channel messages, and how. */
function refusalText({ removed, slackAccountConnected }: WorkspaceSlackPreferences): string {
	if (removed) {
		return "Ask a workspace admin to reconnect Slack before you can turn this setting on.";
	}
	return slackAccountConnected
		? "Reload your preferences to turn this setting on."
		: "Reconnect Slack to turn this setting on.";
}

function channelCountText(count = 0): string {
	return count === 1 ? "1 active monitored channel" : `${count} active monitored channels`;
}
