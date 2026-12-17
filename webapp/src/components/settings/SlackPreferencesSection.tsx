import { type ReactNode, useState } from "react";

import type { SlackUserWorkspacePreferences } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { SlackIcon } from "@/components/icons/brand";
import {
	AlertDialog,
	AlertDialogAction,
	AlertDialogCancel,
	AlertDialogContent,
	AlertDialogDescription,
	AlertDialogFooter,
	AlertDialogHeader,
	AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Field, FieldContent, FieldDescription, FieldLabel } from "@/components/ui/field";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemMedia,
	ItemTitle,
} from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import { Switch } from "@/components/ui/switch";

import {
	SlackPersonalContextField,
	type SlackPersonalContextProblem,
} from "./SlackPersonalContextField";

export interface SlackPreferencesSectionProps {
	workspaces: SlackUserWorkspacePreferences[];
	isSlackLinked: boolean;
	canConnectSlack: boolean;
	onConnectSlack: () => void;
	onToggleChannelMessages: (workspaceSlug: string, channelMessagesAllowed: boolean) => void;
	/** The workspaces whose own write is still out, each one's switch held until it finishes. */
	updatingWorkspaceSlugs?: ReadonlySet<string>;
	/** Turns on the personal context in Slack DMs for a workspace, for the terms the field shows. */
	onGrantPersonalContext: (workspaceSlug: string, termsVersion: number) => void;
	onRevokePersonalContext: (workspaceSlug: string) => void;
	/** The workspaces whose personal-context change is still out. */
	personalContextPendingSlugs?: ReadonlySet<string>;
	/** Why a workspace's last personal-context change did not apply. */
	personalContextProblems?: ReadonlyMap<string, SlackPersonalContextProblem>;
	loading?: boolean;
	isError?: boolean;
	/** The thrown query error behind `isError`. */
	error?: unknown;
	onRetry?: () => void;
	pending: boolean;
}

const NO_WORKSPACES: ReadonlySet<string> = new Set();
const NO_PROBLEMS: ReadonlyMap<string, SlackPersonalContextProblem> = new Map();

export function SlackPreferencesSection({
	workspaces,
	isSlackLinked,
	canConnectSlack,
	onConnectSlack,
	onToggleChannelMessages,
	updatingWorkspaceSlugs = NO_WORKSPACES,
	onGrantPersonalContext,
	onRevokePersonalContext,
	personalContextPendingSlugs = NO_WORKSPACES,
	personalContextProblems = NO_PROBLEMS,
	loading = false,
	isError = false,
	error,
	onRetry,
	pending,
}: SlackPreferencesSectionProps) {
	const rows = workspaces.map((workspace) => {
		// The server lists a paused workspace only while the person holds a grant there.
		const { paused, slackAccountConnected } = workspace;
		// After a Slack disconnect the person can withdraw a grant, but not give one.
		const personalContext = (slackAccountConnected || workspace.personalContext.granted) && (
			<SlackPersonalContextField
				workspaceSlug={workspace.workspaceSlug}
				slackWorkspaceName={workspace.slackTeamName ?? workspace.slackTeamId}
				granted={workspace.personalContext.granted}
				grantedAt={workspace.personalContext.grantedAt}
				currentTermsVersion={workspace.personalContext.termsVersion}
				pending={personalContextPendingSlugs.has(workspace.workspaceSlug)}
				paused={paused}
				problem={personalContextProblems.get(workspace.workspaceSlug)}
				onGrant={(termsVersion) => onGrantPersonalContext(workspace.workspaceSlug, termsVersion)}
				onRevoke={() => onRevokePersonalContext(workspace.workspaceSlug)}
			/>
		);
		return paused ? (
			<PausedWorkspaceRow
				key={workspace.workspaceSlug}
				workspace={workspace}
				personalContext={personalContext}
			/>
		) : (
			<WorkspacePreferenceRow
				key={workspace.workspaceSlug}
				workspace={workspace}
				isUpdating={updatingWorkspaceSlugs.has(workspace.workspaceSlug)}
				onToggleChannelMessages={onToggleChannelMessages}
				personalContext={personalContext}
			/>
		);
	});

	let body: ReactNode;
	if (loading) {
		body = <WorkspacePreferenceSkeleton />;
	} else if (isError) {
		body = (
			<QueryErrorAlert
				error={error}
				title="We could not load your Slack preferences"
				pending={pending}
				onRetry={onRetry}
			/>
		);
	} else if (!isSlackLinked) {
		body = (
			<div className="space-y-3">
				<ItemGroup>
					<Item variant="outline" role="listitem">
						<ItemMedia variant="icon">
							<SlackIcon />
						</ItemMedia>
						<ItemContent>
							<ItemTitle>Slack is not connected</ItemTitle>
							<ItemDescription>
								{rows.length > 0
									? "You can still turn off the use of your channel messages. Connect Slack again to allow them."
									: "Connect Slack to manage your channel-message preference from Hephaestus."}
							</ItemDescription>
						</ItemContent>
						<ItemActions>
							{canConnectSlack ? (
								<Button variant="outline" size="sm" onClick={onConnectSlack}>
									<SlackIcon className="mr-1.5 size-3.5" />
									Connect Slack
								</Button>
							) : (
								<Badge variant="secondary">Not available</Badge>
							)}
						</ItemActions>
					</Item>
				</ItemGroup>
				{rows}
			</div>
		);
	} else if (workspaces.length === 0) {
		body = (
			<ItemGroup>
				<Item variant="outline" role="listitem">
					<ItemMedia variant="icon">
						<SlackIcon />
					</ItemMedia>
					<ItemContent>
						<ItemTitle>
							Slack is connected
							<Badge variant="success">Connected</Badge>
						</ItemTitle>
						<ItemDescription>
							No linked Hephaestus workspace currently has this Slack workspace installed.
						</ItemDescription>
					</ItemContent>
				</Item>
			</ItemGroup>
		);
	} else {
		body = <div className="space-y-3">{rows}</div>;
	}

	return (
		<section className="space-y-4" aria-labelledby="slack-preferences-heading">
			<div className="space-y-1">
				<div className="flex items-center gap-2">
					<SlackIcon className="size-5" />
					<h2 id="slack-preferences-heading" className="text-xl font-semibold">
						Slack
					</h2>
				</div>
				<p className="text-sm text-muted-foreground">
					Connect your Slack account, and choose whether Hephaestus can use your messages in
					monitored channels as context for your feedback and Hephaestus’s answers.
				</p>
			</div>

			{body}
		</section>
	);
}

/**
 * One workspace's preference group in the shape it loads into. How many workspaces there are is not
 * known yet, so one stands for them; it claims no connection, status or workspace.
 */
function WorkspacePreferenceSkeleton() {
	return (
		<div
			role="group"
			aria-label="Loading Slack preferences"
			aria-busy="true"
			className="space-y-4 rounded-lg border p-4"
		>
			<div className="space-y-1">
				<div className="flex flex-wrap items-center gap-2">
					<Skeleton className="h-5 w-32" />
					<Skeleton className="h-5 w-24" />
				</div>
				<Skeleton className="h-4 w-48" />
				<Skeleton className="h-4 w-40" />
			</div>
			<div className="flex items-start justify-between gap-4">
				<div className="min-w-0 flex-1 space-y-2">
					<Skeleton className="h-4 w-56 max-w-full" />
					<Skeleton className="h-12 w-full" />
				</div>
				<Skeleton className="h-5 w-9 shrink-0" />
			</div>
		</div>
	);
}

/**
 * A workspace whose Slack an admin paused. The server lists it only while the person holds a
 * personal-context grant there, so the row holds only that grant, which the person can turn off.
 */
function PausedWorkspaceRow({
	workspace,
	personalContext,
}: {
	workspace: SlackUserWorkspacePreferences;
	personalContext: ReactNode;
}) {
	return (
		<div
			role="group"
			aria-label={`${workspace.workspaceName} Slack preferences`}
			className="space-y-4 rounded-lg border p-4"
		>
			<div className="space-y-1">
				<div className="flex flex-wrap items-center gap-2">
					<h3 className="text-sm font-medium">{workspace.workspaceName}</h3>
					<Badge variant="outline">Slack paused</Badge>
				</div>
				<p className="text-xs text-muted-foreground">
					Slack workspace {workspace.slackTeamName ?? workspace.slackTeamId}
				</p>
			</div>
			{personalContext}
		</div>
	);
}

interface WorkspacePreferenceRowProps {
	workspace: SlackUserWorkspacePreferences;
	isUpdating: boolean;
	onToggleChannelMessages: (workspaceSlug: string, channelMessagesAllowed: boolean) => void;
	/** The workspace's personal-context field, below its channel-message preference. */
	personalContext: ReactNode;
}

function WorkspacePreferenceRow({
	workspace,
	isUpdating,
	onToggleChannelMessages,
	personalContext,
}: WorkspacePreferenceRowProps) {
	const switchId = `slack-channel-messages-${workspace.workspaceSlug}`;
	const channelMessagesAllowed = workspace.channelMessagesAllowed ?? true;
	// After a Slack disconnect the person can still turn message use off, but not on.
	const allowRefused = !workspace.slackAccountConnected && !channelMessagesAllowed;

	// Turning the toggle OFF *deletes* already-collected channel messages — irreversible, so it is
	// confirmed. Turning it ON only starts collecting from now on, so it stays instant.
	const [confirmingOff, setConfirmingOff] = useState(false);

	// The switch shows the saved value, so it refuses the change and asks for it instead.
	const handleCheckedChange = (checked: boolean, details: { cancel: () => void }) => {
		details.cancel();
		if (checked) {
			onToggleChannelMessages(workspace.workspaceSlug, true);
			return;
		}
		setConfirmingOff(true);
	};

	return (
		<div
			role="group"
			aria-label={`${workspace.workspaceName} Slack preferences`}
			className="space-y-4 rounded-lg border p-4"
		>
			<div className="space-y-1">
				<div className="flex flex-wrap items-center gap-2">
					<h3 className="text-sm font-medium">{workspace.workspaceName}</h3>
					<Badge variant={channelMessagesAllowed ? "success" : "outline"}>
						{channelMessagesAllowed ? "Message use on" : "Message use off"}
					</Badge>
					{!workspace.slackAccountConnected && <Badge variant="outline">Slack not connected</Badge>}
				</div>
				<p className="text-xs text-muted-foreground">
					Slack workspace {workspace.slackTeamName ?? workspace.slackTeamId}
				</p>
				<p className="text-xs text-muted-foreground">
					{channelCountText(workspace.activeMonitoredChannelCount)}
				</p>
			</div>

			<Field orientation="horizontal">
				<FieldContent>
					<FieldLabel>Use your channel messages</FieldLabel>
					<FieldDescription>
						When this is on, messages you send in monitored Slack channels can be used as context
						for your private conversations with Hephaestus. Turning it off deletes the
						channel-message data already collected from you in this workspace.
					</FieldDescription>
					{allowRefused && (
						<FieldDescription id={`${switchId}-connect`}>
							Connect Slack again to allow your channel messages.
						</FieldDescription>
					)}
				</FieldContent>
				<Switch
					id={switchId}
					checked={channelMessagesAllowed}
					onCheckedChange={handleCheckedChange}
					aria-describedby={allowRefused ? `${switchId}-connect` : undefined}
					// Read-only and pending, not disabled: a confirmed turn-off gives focus back to this switch.
					readOnly={allowRefused}
					pending={isUpdating}
					aria-busy={isUpdating}
					data-agent-hidden
					data-agent-confirm={`Allows or stops the use of your Slack channel messages in ${workspace.workspaceName}. Turning it off deletes the messages collected so far.`}
				/>
			</Field>

			{personalContext}

			<AlertDialog
				open={confirmingOff}
				onOpenChange={(open) => {
					if (!open && !isUpdating) {
						setConfirmingOff(false);
					}
				}}
			>
				<AlertDialogContent>
					<AlertDialogHeader>
						<AlertDialogTitle>Stop using your channel messages?</AlertDialogTitle>
						<AlertDialogDescription>
							Hephaestus will stop reading your messages in monitored channels of{" "}
							{workspace.workspaceName} and{" "}
							<strong>
								permanently delete the channel-message data already collected from you
							</strong>{" "}
							in this workspace. Your messages in Slack itself are untouched. You cannot undo this.
						</AlertDialogDescription>
					</AlertDialogHeader>
					<AlertDialogFooter>
						<AlertDialogCancel disabled={isUpdating}>Cancel</AlertDialogCancel>
						<AlertDialogAction
							variant="destructive"
							pending={isUpdating}
							onClick={() => {
								onToggleChannelMessages(workspace.workspaceSlug, false);
								setConfirmingOff(false);
							}}
						>
							Stop using and delete
						</AlertDialogAction>
					</AlertDialogFooter>
				</AlertDialogContent>
			</AlertDialog>
		</div>
	);
}

function channelCountText(count = 0): string {
	return count === 1 ? "1 active monitored channel" : `${count} active monitored channels`;
}
