import { type ReactNode, useState } from "react";

import type { WorkspaceSlackPreferences } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { SlackIcon } from "@/components/icons/brand";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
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
import { hasText } from "@/lib/text";

import { SlackPersonalContextField } from "./SlackPersonalContextField";

export interface SlackPreferencesSectionProps {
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
	onRevokePersonalContext: (workspaceSlug: string) => void;
	/** The workspaces whose withdrawal of the personal context is still out. */
	personalContextPendingSlugs?: ReadonlySet<string>;
	/** Why a workspace's last withdrawal of the personal context did not apply. */
	personalContextErrors?: ReadonlyMap<string, unknown>;
	loading?: boolean;
	isError?: boolean;
	/** The thrown query error behind `isError`. */
	error?: unknown;
	onRetry?: () => void;
	pending: boolean;
}

const NO_WORKSPACES: ReadonlySet<string> = new Set();
const NO_ERRORS: ReadonlyMap<string, unknown> = new Map();

export function SlackPreferencesSection({
	workspaces,
	isSlackLinked,
	canConnectSlack,
	onConnectSlack,
	onToggleChannelMessages,
	updatingWorkspaceSlugs = NO_WORKSPACES,
	onRevokePersonalContext,
	personalContextPendingSlugs = NO_WORKSPACES,
	personalContextErrors = NO_ERRORS,
	changedWorkspaceSlugs = NO_WORKSPACES,
	loading = false,
	isError = false,
	error,
	onRetry,
	pending,
}: SlackPreferencesSectionProps) {
	const rows = workspaces.map((workspace) => {
		const { removed, slackAccountConnected, bindingRevision } = workspace;
		const canAllow = !removed && slackAccountConnected && hasText(bindingRevision) && !isError;
		// Whatever happened to the connection, a grant that is left can be withdrawn.
		const personalContext = workspace.personalContext.granted && (
			<SlackPersonalContextField
				workspaceSlug={workspace.workspaceSlug}
				slackWorkspaceName={workspace.slackTeamName ?? workspace.slackTeamId}
				grantedAt={workspace.personalContext.grantedAt}
				pending={personalContextPendingSlugs.has(workspace.workspaceSlug)}
				error={personalContextErrors.get(workspace.workspaceSlug)}
				onRevoke={() => onRevokePersonalContext(workspace.workspaceSlug)}
			/>
		);
		return (
			<WorkspacePreferenceRow
				key={workspace.workspaceSlug}
				workspace={workspace}
				canAllow={canAllow}
				changed={changedWorkspaceSlugs.has(workspace.workspaceSlug)}
				// A failed read has its own Retry above the rows.
				onReload={isError ? undefined : onRetry}
				reloading={pending}
				isUpdating={updatingWorkspaceSlugs.has(workspace.workspaceSlug)}
				personalContextPending={personalContextPendingSlugs.has(workspace.workspaceSlug)}
				onToggleChannelMessages={onToggleChannelMessages}
				personalContext={personalContext}
			/>
		);
	});

	// A rejected choice reports in its own row. The read after it can remove that row. A failed
	// withdrawal needs no such place: its field goes only when the grant is gone.
	const listed = new Set(workspaces.map(({ workspaceSlug }) => workspaceSlug));
	const lostItsPlace = !loading && [...changedWorkspaceSlugs].some((slug) => !listed.has(slug));

	let body: ReactNode;
	if (loading) {
		body = <WorkspacePreferenceSkeleton />;
	} else if (isError && rows.length === 0) {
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
							None of your Hephaestus workspaces is connected to this Slack workspace.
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
					monitored channels.
				</p>
			</div>

			{lostItsPlace && (
				<Alert urgent>
					<AlertTitle>Your change was not saved. Check your Slack connection.</AlertTitle>
				</Alert>
			)}
			{isError && rows.length > 0 && (
				<QueryErrorAlert
					error={error}
					title="We could not refresh your Slack preferences"
					pending={pending}
					onRetry={onRetry}
				/>
			)}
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

interface WorkspacePreferenceRowProps {
	workspace: WorkspaceSlackPreferences;
	isUpdating: boolean;
	personalContextPending: boolean;
	canAllow: boolean;
	changed: boolean;
	onReload?: () => void;
	reloading: boolean;
	onToggleChannelMessages: SlackPreferencesSectionProps["onToggleChannelMessages"];
	/** The workspace's personal-context field, below its channel-message preference. */
	personalContext: ReactNode;
}

function WorkspacePreferenceRow({
	workspace,
	isUpdating,
	personalContextPending,
	canAllow,
	changed,
	onReload,
	reloading,
	onToggleChannelMessages,
	personalContext,
}: WorkspacePreferenceRowProps) {
	const switchId = `slack-channel-messages-${workspace.workspaceSlug}`;
	const channelMessagesAllowed = workspace.channelMessagesAllowed ?? true;
	// After a Slack disconnect, or a removal of the app, the person can still turn message use off, but not on.
	const allowRefused = !canAllow && !channelMessagesAllowed;
	// A removed app has no connection to verify, so a reload cannot help there.
	const unverified =
		!workspace.removed && workspace.slackAccountConnected && !hasText(workspace.bindingRevision);
	// The workspace's own write ends with a read, which can still verify the connection.
	const settling = isUpdating || personalContextPending;
	const refusalId = allowRefused && !(unverified && settling) ? `${switchId}-refusal` : undefined;

	// Turning the toggle OFF *deletes* already-collected channel messages — irreversible, so it is
	// confirmed. Turning it ON only starts collecting from now on, so it stays instant.
	const [confirmingOff, setConfirmingOff] = useState(false);

	// The switch shows the saved value, so it refuses the change and asks for it instead.
	const handleCheckedChange = (checked: boolean, details: { cancel: () => void }) => {
		details.cancel();
		if (checked) {
			if (canAllow && hasText(workspace.bindingRevision)) {
				onToggleChannelMessages(workspace.workspaceSlug, true, workspace.bindingRevision);
			}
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
					{workspace.removed && <Badge variant="outline">Slack removed</Badge>}
					{!workspace.slackAccountConnected && <Badge variant="outline">Slack not connected</Badge>}
				</div>
				<p className="text-xs text-muted-foreground">
					Slack workspace {workspace.slackTeamName ?? workspace.slackTeamId}
				</p>
				<p className="text-xs text-muted-foreground">
					{channelCountText(workspace.activeMonitoredChannelCount)}
				</p>
			</div>

			{(changed || (unverified && !settling)) && (
				<Alert urgent={changed}>
					<AlertTitle>
						{changed ? "Your Slack change was not saved" : "Check your Slack connection"}
					</AlertTitle>
					<AlertDescription>
						{unverified ? (
							<>
								You can still turn settings off. Reload your preferences before turning them on.
								{onReload && (
									<Button variant="outline" size="sm" pending={reloading} onClick={onReload}>
										{reloading ? "Reloading…" : "Reload preferences"}
									</Button>
								)}
							</>
						) : (
							"Check the Slack workspace and your preferences, then choose again."
						)}
					</AlertDescription>
				</Alert>
			)}

			<Field orientation="horizontal">
				<FieldContent>
					<FieldLabel>Use your channel messages</FieldLabel>
					<FieldDescription>
						When this is on, Hephaestus reviews the messages you send in monitored Slack channels.
						It also uses them in its answers to you, and in its reviews and answers for other people
						who wrote in the same thread. Turning it off deletes the messages already collected from
						you in this workspace, and the observations and feedback about you that came from them.
					</FieldDescription>
					{refusalId !== undefined && (
						<FieldDescription id={refusalId}>{refusalText(workspace)}</FieldDescription>
					)}
				</FieldContent>
				<Switch
					id={switchId}
					checked={channelMessagesAllowed}
					onCheckedChange={handleCheckedChange}
					aria-describedby={refusalId}
					// Read-only and pending, not disabled: a confirmed turn-off gives focus back to this switch.
					readOnly={allowRefused}
					pending={isUpdating}
					aria-busy={isUpdating}
					data-agent-hidden
					data-agent-confirm={`Allows or stops the use of your Slack channel messages in ${workspace.workspaceName}. Turning it off deletes the messages already collected from you in this workspace, and the observations and feedback about you that came from them.`}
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
							{workspace.workspaceName}. It will{" "}
							<strong>
								permanently delete the messages already collected from you in this workspace, and
								the observations and feedback about you that came from them
							</strong>
							. Your messages in Slack itself are untouched. You cannot undo this.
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

/** Who can make it possible again to allow channel messages, and how. */
function refusalText({ removed, slackAccountConnected }: WorkspaceSlackPreferences): string {
	if (removed) {
		return "An admin of this workspace must connect Slack again before you can allow your channel messages.";
	}
	return slackAccountConnected
		? "Reload your preferences to allow your channel messages."
		: "Connect Slack again to allow your channel messages.";
}

function channelCountText(count = 0): string {
	return count === 1 ? "1 active monitored channel" : `${count} active monitored channels`;
}
