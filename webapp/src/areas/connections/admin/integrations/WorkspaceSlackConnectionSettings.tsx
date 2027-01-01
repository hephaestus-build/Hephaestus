import { CalendarClockIcon, ExternalLinkIcon } from "lucide-react";
import { type ReactNode, useState } from "react";

import type { ConnectionProblem, DisconnectEffects } from "@/api/types.gen";
import type { DisconnectTarget } from "@/areas/connections/lib/disconnect-target";
import { DocLink } from "@/components/patterns/details/DocLink";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
	Card,
	CardContent,
	CardDescription,
	CardFooter,
	CardHeader,
	CardTitle,
} from "@/components/ui/card";
import { toolSource } from "@/integrations/tools";
import type { PanelState } from "@/lib/panel-state";

import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { formatDate } from "@/lib/dates";
import { DisconnectDialog } from "./DisconnectDialog";
import { WorkspaceIntegrationErasing } from "./WorkspaceIntegrationErasing";
import { WorkspaceIntegrationNotEnabled } from "./WorkspaceIntegrationNotEnabled";

const SlackIcon = toolSource("SLACK").mark;

/** Takes focus when an erasure removes the controls that started it: the card stays and offers to connect. */
const SLACK_HEADING_ID = "slack-connection-heading";

/** What Slack said about the token and the scopes it holds; only a reconnect grants a missing one. */
type SlackScopeCheck = PanelState<{
	accepted: boolean;
	missingScopes: readonly string[];
	onRetry: () => void;
	pending: boolean;
}>;

export type WorkspaceSlackConnectionSettingsProps =
	/** This instance has not enabled Slack, so the card offers no connect action. */
	| {
			state: "not-enabled";
			/** When the data of a removed Slack app is due for its erasure. An earlier erasure needs Slack enabled. */
			eraseAfter?: Date;
	  }
	/** The data of an ended connection is due and still here, so nothing can connect yet. */
	| { state: "erasing" }
	/** The server offers no action that this build knows, so the card only says what Slack is for. */
	| { state: "no-action" }
	| {
			state: "disconnected";
			/** Starts Slack's OAuth; the page leaves for Slack when it succeeds. */
			onConnect: () => void;
			pending: boolean;
			/** Present while the data of a Slack app that was removed in Slack waits for its erasure. */
			erasure?: {
				eraseAfter: Date;
				/** Absent until the server names the connection: the card then offers no earlier erasure. */
				target?: DisconnectTarget;
				effects: DisconnectEffects | undefined;
				/** The caller reports the outcome. The confirmation closes before it is known. */
				onEraseNow: (target: DisconnectTarget) => void;
				pending: boolean;
			};
	  }
	| {
			state: "connected";
			appUnavailable?: boolean;
			problem?: ConnectionProblem;
			scopeCheck: SlackScopeCheck;
			/**
			 * Starts Slack's OAuth again for the same Slack workspace, which replaces the stored token and
			 * keeps the connection, its channels and their data; the page leaves for Slack when it succeeds.
			 */
			onReconnect: () => void;
			reconnectPending: boolean;
			/** Absent until the server names the active connection: the card then offers no disconnect. */
			disconnectTarget?: DisconnectTarget;
			disconnectEffects: DisconnectEffects | undefined;
			/** The caller reports the outcome. The confirmation closes before it is known. */
			onDisconnect: (target: DisconnectTarget) => void;
			disconnectPending: boolean;
	  };

export function WorkspaceSlackConnectionSettings(props: WorkspaceSlackConnectionSettingsProps) {
	return (
		<Card>
			<CardHeader>
				<CardTitle
					id={SLACK_HEADING_ID}
					tabIndex={-1}
					className="flex items-center gap-2"
					render={
						<h2>
							{SlackIcon && <SlackIcon aria-hidden className="size-4" />}
							{props.state === "connected" ? "Slack app" : "Slack integration"}
						</h2>
					}
				/>
				{/* The invitation is for a workspace that has not installed the app. */}
				{props.state !== "connected" && (
					<CardDescription>
						Direct messages continue your personal conversation in Hephaestus. In channels you
						activate, start a message with @Hephaestus to get an answer in the thread.{" "}
						<DocLink doc="slackPermissions">Set up the Slack app for your team</DocLink> before you
						connect.
					</CardDescription>
				)}
			</CardHeader>

			{props.state === "connected" && <SlackConnected {...props} />}
			{props.state === "not-enabled" && (
				<>
					{props.eraseAfter !== undefined && (
						<CardContent>
							<ErasureDateNotice eraseAfter={props.eraseAfter}>
								Hephaestus does not use the data. You cannot erase it earlier, because Slack is not
								enabled on this instance.
							</ErasureDateNotice>
						</CardContent>
					)}
					<CardFooter>
						<WorkspaceIntegrationNotEnabled displayName="Slack" doc="slackIntegration" />
					</CardFooter>
				</>
			)}
			{props.state === "erasing" && (
				<CardContent>
					<WorkspaceIntegrationErasing />
				</CardContent>
			)}
			{props.state === "disconnected" && <SlackDisconnected {...props} />}
		</Card>
	);
}

function ErasureDateNotice({ eraseAfter, children }: { eraseAfter: Date; children: ReactNode }) {
	return (
		<Alert variant="warning">
			<CalendarClockIcon />
			<AlertTitle>Slack data is erased on {formatDate(eraseAfter)}</AlertTitle>
			<AlertDescription>
				Someone removed the Hephaestus app in Slack, or Slack revoked its access. {children}
			</AlertDescription>
		</Alert>
	);
}

function SlackDisconnected({
	onConnect,
	pending,
	erasure,
}: Extract<WorkspaceSlackConnectionSettingsProps, { state: "disconnected" }>) {
	const [confirming, setConfirming] = useState<DisconnectTarget | null>(null);
	// Once the data is erased, its date and this button leave the card.
	const keepFocusOnPage = useFocusOnLeave(SLACK_HEADING_ID);
	const target = erasure?.target;

	return (
		<>
			{erasure && (
				<CardContent>
					<ErasureDateNotice eraseAfter={erasure.eraseAfter}>
						Until then, Hephaestus does not use the data. To keep it, connect the same Slack
						workspace again. To connect a different one, erase the data first.
					</ErasureDateNotice>
				</CardContent>
			)}
			<CardFooter className="flex-wrap gap-2">
				<Button
					pending={pending}
					onClick={onConnect}
					disabled={erasure?.pending}
					className="flex-1"
				>
					{pending ? (
						"Redirecting to Slack…"
					) : (
						<>
							Connect Slack workspace
							<ExternalLinkIcon className="size-3.5" />
						</>
					)}
				</Button>
				{erasure && target && (
					<Button
						ref={keepFocusOnPage}
						variant="destructive-outline"
						onClick={() => setConfirming(target)}
						disabled={pending}
						pending={erasure.pending}
					>
						{erasure.pending ? "Erasing…" : "Erase now…"}
					</Button>
				)}
			</CardFooter>

			{erasure && (
				<DisconnectDialog
					target={confirming}
					tool="SLACK"
					ended
					effects={erasure.effects}
					onConfirm={erasure.onEraseNow}
					onClose={() => setConfirming(null)}
				/>
			)}
		</>
	);
}

/** What the connected card says about the token, most urgent first. */
type TokenStatus =
	| "unreadable"
	| "refused"
	| "scopes-missing"
	| "check-failed"
	| "checking"
	| "connected";

function tokenStatusOf(
	problem: ConnectionProblem | undefined,
	scopeCheck: SlackScopeCheck,
): TokenStatus {
	if (problem?.type === "CREDENTIAL_UNREADABLE") {
		return "unreadable";
	}
	if (problem?.type === "CREDENTIAL_REFUSED") {
		return "refused";
	}
	if (scopeCheck.status === "ready") {
		if (!scopeCheck.accepted) {
			return "refused";
		}
		return scopeCheck.missingScopes.length > 0 ? "scopes-missing" : "connected";
	}
	return scopeCheck.status === "error" ? "check-failed" : "checking";
}

const TOKEN_BADGE = {
	unreadable: { label: "Token unreadable", variant: "warning" },
	refused: { label: "Token not confirmed", variant: "warning" },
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
	refused:
		"Slack did not confirm this token. Until it accepts one again, Hephaestus does not use the Slack data of this workspace. This alone erases nothing. Messages are still deleted when their retention period ends. If someone removed the app in Slack, select Disconnect Slack, which erases the data now. If the app is still installed, allow the IP address of the Hephaestus server in the settings of the Slack app, or reconnect Slack.",
	"check-failed":
		"Hephaestus could not ask Slack which permissions this token holds. Check again, or reconnect Slack if it keeps failing.",
	checking: "Hephaestus is asking Slack which permissions this token holds.",
	connected: "Slack confirmed the app’s permissions. The connection check sends no messages.",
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
	appUnavailable,
	problem,
	scopeCheck,
	onReconnect,
	reconnectPending,
	disconnectTarget,
	disconnectEffects,
	onDisconnect,
	disconnectPending,
}: Extract<WorkspaceSlackConnectionSettingsProps, { state: "connected" }>) {
	const status = tokenStatusOf(problem, scopeCheck);
	const needsReconnect =
		status === "unreadable" || status === "refused" || status === "scopes-missing";
	const missingScopes = scopeCheck.status === "ready" ? scopeCheck.missingScopes : [];
	const [confirming, setConfirming] = useState<DisconnectTarget | null>(null);
	// Once Slack is disconnected, the connected controls leave with this button.
	const keepFocusOnPage = useFocusOnLeave(SLACK_HEADING_ID);

	return (
		<>
			{appUnavailable !== true && (
				<CardContent className="space-y-2">
					<Badge variant={TOKEN_BADGE[status].variant}>{TOKEN_BADGE[status].label}</Badge>
					<p className="text-sm text-muted-foreground">
						{status === "scopes-missing" ? (
							<MissingScopes scopes={missingScopes} />
						) : (
							TOKEN_DESCRIPTION[status]
						)}
					</p>
				</CardContent>
			)}

			<CardFooter className="flex-wrap justify-end gap-2">
				{appUnavailable !== true && scopeCheck.status !== "loading" && status !== "unreadable" && (
					<Button
						pending={scopeCheck.pending}
						variant="outline"
						disabled={reconnectPending || disconnectPending}
						onClick={scopeCheck.onRetry}
					>
						{scopeCheck.pending ? "Checking…" : "Check connection"}
					</Button>
				)}
				{appUnavailable !== true && (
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
				)}
				{disconnectTarget && (
					<Button
						ref={keepFocusOnPage}
						variant="destructive-outline"
						onClick={() => setConfirming(disconnectTarget)}
						disabled={reconnectPending}
						pending={disconnectPending}
					>
						{disconnectPending ? "Disconnecting…" : "Disconnect Slack…"}
					</Button>
				)}
			</CardFooter>

			<DisconnectDialog
				target={confirming}
				tool="SLACK"
				effects={disconnectEffects}
				onConfirm={onDisconnect}
				onClose={() => setConfirming(null)}
			/>
		</>
	);
}
