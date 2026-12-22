import { ExternalLinkIcon } from "lucide-react";
import { useState } from "react";
import type { PanelState } from "@/components/common/panel-state";

import type { DisconnectTarget } from "@/areas/connections/lib/disconnect-target";
import { DocLink } from "@/components/common/DocLink";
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
import { Card, CardContent, CardDescription, CardFooter, CardHeader } from "@/components/ui/card";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemMedia,
	ItemTitle,
} from "@/components/ui/item";

import { useFocusOnLeave } from "@/components/common/use-focus-on-leave";
import { WorkspaceIntegrationCardHeading } from "./WorkspaceIntegrationCardHeading";
import { WorkspaceIntegrationNotEnabled } from "./WorkspaceIntegrationNotEnabled";

/** Takes focus when a disconnect removes the connected controls: the card offers to connect again. */
const SLACK_HEADING_ID = "slack-connection-heading";

/** What Slack said about the scopes the token holds; only a reconnect grants a missing one. */
type SlackScopeCheck = PanelState<{ missingScopes: readonly string[] }>;

export type WorkspaceSlackConnectionSettingsProps =
	/** This instance has not enabled Slack, so the card offers no connect action. */
	| { state: "not-enabled" }
	| {
			state: "disconnected";
			/** Starts Slack's OAuth; the page leaves for Slack when it succeeds. */
			onConnect: () => void;
			pending: boolean;
	  }
	| {
			state: "connected";
			credentialsUnreadableSince?: Date;
			scopeCheck: SlackScopeCheck;
			/**
			 * Starts Slack's OAuth again for the same Slack workspace, which replaces the stored token and
			 * keeps the connection, its channels and their data; the page leaves for Slack when it succeeds.
			 */
			onReconnect: () => void;
			reconnectPending: boolean;
			/** Absent until the server names the active connection: the card then offers no disconnect. */
			disconnectTarget?: DisconnectTarget;
			/** The confirm dialog closes when it resolves and stays open when it rejects. */
			onDisconnect: (target: DisconnectTarget) => Promise<void>;
			disconnectPending: boolean;
	  };

export function WorkspaceSlackConnectionSettings(props: WorkspaceSlackConnectionSettingsProps) {
	return (
		<Card>
			<CardHeader>
				<WorkspaceIntegrationCardHeading
					id={SLACK_HEADING_ID}
					tabIndex={-1}
					className="flex items-center gap-2"
				>
					<SlackIcon className="size-4" />
					Slack integration
				</WorkspaceIntegrationCardHeading>
				<CardDescription>
					Install Hephaestus in Slack to talk with Hephaestus in direct messages, manage privacy
					controls in App Home, and monitor channels you choose. Hephaestus stores no channel
					messages until an admin activates a channel.
				</CardDescription>
			</CardHeader>

			{props.state === "connected" && <SlackConnected {...props} />}
			{props.state === "not-enabled" && (
				<CardFooter>
					<WorkspaceIntegrationNotEnabled displayName="Slack" doc="slackIntegration" />
				</CardFooter>
			)}
			{props.state === "disconnected" && (
				<CardFooter>
					<Button pending={props.pending} onClick={props.onConnect} className="w-full">
						{props.pending ? (
							"Redirecting to Slack…"
						) : (
							<>
								Connect Slack workspace
								<ExternalLinkIcon className="size-3.5" />
							</>
						)}
					</Button>
				</CardFooter>
			)}
		</Card>
	);
}

/** What the connected card says about the token, most urgent first. */
type TokenStatus = "unreadable" | "scopes-missing" | "check-failed" | "checking" | "connected";

function tokenStatusOf(
	credentialsUnreadableSince: Date | undefined,
	scopeCheck: SlackScopeCheck,
): TokenStatus {
	if (credentialsUnreadableSince != null) {
		return "unreadable";
	}
	if (scopeCheck.status === "ready") {
		return scopeCheck.missingScopes.length > 0 ? "scopes-missing" : "connected";
	}
	return scopeCheck.status === "error" ? "check-failed" : "checking";
}

const TOKEN_BADGE = {
	unreadable: { label: "Token unreadable", variant: "warning" },
	"scopes-missing": { label: "Permissions missing", variant: "warning" },
	"check-failed": { label: "Permissions unknown", variant: "warning" },
	checking: { label: "Checking permissions", variant: "muted" },
	connected: { label: "Connected", variant: "success" },
} as const satisfies Record<
	TokenStatus,
	{ label: string; variant: "warning" | "success" | "muted" }
>;

const TOKEN_DESCRIPTION = {
	unreadable:
		"Hephaestus cannot post with this token. Reconnect Slack to replace it, or restore the original server key.",
	"check-failed":
		"Hephaestus could not ask Slack which permissions this token holds. Check again, or reconnect Slack if it keeps failing.",
	checking: "Hephaestus is asking Slack which permissions this token holds.",
	connected: "Hephaestus is installed and can post in Slack.",
} as const satisfies Record<Exclude<TokenStatus, "scopes-missing">, string>;

function MissingScopes({ scopes }: { scopes: readonly string[] }) {
	return (
		<>
			Slack has not granted Hephaestus every permission it needs, so some of its work in Slack
			fails. Reconnect Slack to grant{" "}
			{scopes.map((scope, index) => (
				<span key={scope}>
					{index > 0 && ", "}
					<code>{scope}</code>
				</span>
			))}
			. If they are still missing after you reconnect, ask your instance operator to{" "}
			<DocLink doc="slackPermissions">update the Slack app</DocLink>, then reconnect again.
		</>
	);
}

function SlackConnected({
	credentialsUnreadableSince,
	scopeCheck,
	onReconnect,
	reconnectPending,
	disconnectTarget,
	onDisconnect,
	disconnectPending,
}: Extract<WorkspaceSlackConnectionSettingsProps, { state: "connected" }>) {
	const status = tokenStatusOf(credentialsUnreadableSince, scopeCheck);
	const needsReconnect = status === "unreadable" || status === "scopes-missing";
	const missingScopes = scopeCheck.status === "ready" ? scopeCheck.missingScopes : [];
	const [confirming, setConfirming] = useState<DisconnectTarget>();
	const keepFocusOnPage = useFocusOnLeave(SLACK_HEADING_ID);

	const confirmDisconnect = async () => {
		if (!confirming) {
			return;
		}
		try {
			await onDisconnect(confirming);
			setConfirming(undefined);
		} catch {
			// The dialog stays open to try again; the caller has already said why it failed.
		}
	};

	return (
		<>
			<CardContent>
				<Item variant="outline" size="sm">
					<ItemMedia variant="icon">
						<SlackIcon />
					</ItemMedia>
					<ItemContent>
						<ItemTitle>Slack workspace</ItemTitle>
						<ItemDescription className={status === "connected" ? undefined : "line-clamp-none"}>
							{status === "scopes-missing" ? (
								<MissingScopes scopes={missingScopes} />
							) : (
								TOKEN_DESCRIPTION[status]
							)}
						</ItemDescription>
					</ItemContent>
					<ItemActions>
						<Badge variant={TOKEN_BADGE[status].variant}>{TOKEN_BADGE[status].label}</Badge>
					</ItemActions>
				</Item>
			</CardContent>

			<CardFooter className="justify-end gap-2">
				{scopeCheck.status === "error" && status === "check-failed" && (
					<Button pending={scopeCheck.pending} variant="outline" onClick={scopeCheck.onRetry}>
						{scopeCheck.pending ? "Checking…" : "Check again"}
					</Button>
				)}
				<Button
					pending={reconnectPending}
					variant={needsReconnect ? "default" : "outline"}
					onClick={onReconnect}
					disabled={reconnectPending || disconnectPending}
				>
					{reconnectPending ? (
						"Redirecting to Slack…"
					) : (
						<>
							Reconnect Slack
							<ExternalLinkIcon className="size-3.5" />
						</>
					)}
				</Button>
				{disconnectTarget && (
					<Button
						variant="destructive-outline"
						onClick={() => setConfirming(disconnectTarget)}
						disabled={reconnectPending}
						pending={disconnectPending}
					>
						{disconnectPending ? "Disconnecting…" : "Disconnect Slack…"}
					</Button>
				)}
			</CardFooter>

			<AlertDialog
				open={confirming !== undefined}
				onOpenChange={(open) => {
					if (!open) {
						setConfirming(undefined);
					}
				}}
			>
				<AlertDialogContent>
					<AlertDialogHeader>
						<AlertDialogTitle>Disconnect Slack?</AlertDialogTitle>
						<AlertDialogDescription>
							This removes the Slack connection for this workspace. It also erases every stored
							Slack message, thread, and per-channel consent record for this workspace. You cannot
							undo this. Messages already sent in Slack stay there. To use Slack with this workspace
							later, connect it again and activate the channels again. To replace only the stored
							token, use Reconnect Slack instead. It keeps the channels and their data.
						</AlertDialogDescription>
					</AlertDialogHeader>
					<AlertDialogFooter>
						<AlertDialogCancel disabled={disconnectPending}>Cancel</AlertDialogCancel>
						{/* Once Slack is disconnected, the connected controls and this dialog leave together. */}
						<AlertDialogAction
							ref={keepFocusOnPage}
							variant="destructive"
							pending={disconnectPending}
							onClick={() => {
								void confirmDisconnect();
							}}
						>
							{disconnectPending ? "Disconnecting…" : "Disconnect Slack"}
						</AlertDialogAction>
					</AlertDialogFooter>
				</AlertDialogContent>
			</AlertDialog>
		</>
	);
}
