import { differenceInCalendarDays, format } from "date-fns";
import { CheckIcon, CircleAlertIcon, KeyRoundIcon, TriangleAlertIcon } from "lucide-react";
import { useState } from "react";
import type { LoadState } from "@/components/common/panel-state";

import type { OutlineTokenStatus } from "@/api/types.gen";
import {
	CONNECTION_STATE_LABEL,
	type ConnectionState,
} from "@/areas/connections/admin/integrations/sync-format";
import { WorkspaceIntegrationCardHeading } from "@/areas/connections/admin/integrations/WorkspaceIntegrationCardHeading";
import { WorkspaceIntegrationNotEnabled } from "@/areas/connections/admin/integrations/WorkspaceIntegrationNotEnabled";
import type { DisconnectTarget } from "@/areas/connections/lib/disconnect-target";
import { RelativeTime } from "@/components/common/RelativeTime";
import { definitionFor } from "@/components/common/status-def";
import { useFocusOnLeave } from "@/components/common/use-focus-on-leave";
import { useNow } from "@/components/common/use-now";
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
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardFooter, CardHeader } from "@/components/ui/card";
import { Field, FieldDescription, FieldError, FieldGroup, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Skeleton } from "@/components/ui/skeleton";
import { asDate } from "@/lib/dates";
import { hasText } from "@/lib/text";

export interface OutlineConnectInput {
	serverUrl: string;
	token: string;
}

export interface OutlineConnectCardProps {
	connected: boolean;
	/**
	 * The connection's lifecycle state, shown through `CONNECTION_STATE_LABEL`. A newer server can name a
	 * state that this build does not know: the card then says that the status is unknown.
	 */
	connectionState?: ConnectionState;
	connectionLabel?: string;
	tokenStatus?: OutlineTokenStatus;
	tokenState?: LoadState;
	connectPending?: boolean;
	disconnectPending?: boolean;
	errorMessage?: string;
	/** This instance has not enabled Outline, so the card offers no connect form and says so instead. */
	notEnabled?: boolean;
	onConnect: (input: OutlineConnectInput) => void;
	/** Absent while there is nothing to disconnect. */
	disconnectTarget?: DisconnectTarget;
	onDisconnect: (target: DisconnectTarget) => void;
	replaceTokenPending?: boolean;
	/** Why the last key replacement failed, in the server's words. */
	replaceTokenError?: string;
	/** Stores a new key on the existing connection. Resolves to whether Outline accepted it. */
	onReplaceToken: (token: string) => Promise<boolean>;
}

// Client-side format hint only — the server re-validates the URL through the SSRF guard on connect.
const HTTPS_URL = /^https:\/\/.+/iu;
const CLOUD_SERVER_URL = "https://app.getoutline.com";

/** Inside this window the admin has to act: Outline keys cannot be rotated through the API. */
const EXPIRY_WARNING_DAYS = 14;

/**
 * Takes focus when a disconnect removes the connected card. The page remounts this card for the new
 * connection, and the id carries over, so focus lands on Connect Outline.
 */
const OUTLINE_HEADING_ID = "outline-connection-heading";

/**
 * The Outline lifecycle card — the one piece with no SCM/Slack analogue, because Outline is an
 * API-token paste rather than an OAuth install.
 *
 * When disconnected it is the connect form (server URL + API token). When connected it names the
 * linked instance and shows the stored token's health plus a guarded disconnect; the connection plane
 * itself — health, freshness, webhook diagnostics, running-job progress and the Sync/Cancel controls —
 * lives in the shared `WorkspaceSyncStatusHeader` above this card, and which collections are mirrored is
 * managed in `OutlineCollectionsSection` below it. Pure presentation.
 */
export function OutlineConnectCard({
	connected,
	connectionState,
	connectionLabel,
	tokenStatus,
	tokenState,
	connectPending = false,
	disconnectPending = false,
	errorMessage,
	notEnabled = false,
	onConnect,
	disconnectTarget,
	onDisconnect,
	replaceTokenPending = false,
	replaceTokenError,
	onReplaceToken,
}: OutlineConnectCardProps) {
	const [serverUrl, setServerUrl] = useState("");
	const [token, setToken] = useState("");
	const isConnectionActive = connectionState === "ACTIVE";
	const stateLabel =
		connectionState === undefined
			? "connected"
			: definitionFor(CONNECTION_STATE_LABEL, connectionState, "status unknown");
	const [confirming, setConfirming] = useState<DisconnectTarget>();
	const keepFocusOnPage = useFocusOnLeave(OUTLINE_HEADING_ID);

	const serverUrlInvalid = serverUrl.length > 0 && !HTTPS_URL.test(serverUrl.trim());
	const canConnect = HTTPS_URL.test(serverUrl.trim()) && token.trim().length > 0 && !connectPending;

	return (
		<div className="space-y-6">
			<Card>
				<CardHeader>
					<WorkspaceIntegrationCardHeading id={OUTLINE_HEADING_ID} tabIndex={-1}>
						{connected ? "Outline connection" : "Connect Outline"}
					</WorkspaceIntegrationCardHeading>
					{!connected && (
						<CardDescription>
							Mirror Outline collections so their design docs and decision records reach practice
							reviews as context. Use a dedicated bot-user API token. After you connect, you choose
							exactly which collections are mirrored.
						</CardDescription>
					)}
				</CardHeader>

				<CardContent className="space-y-4">
					{connected && (
						<>
							{/* Which Outline instance is linked — the one fact the connection plane above doesn't
							    carry. The green check is a claim that syncing works, so it is spent only on ACTIVE;
							    any other state is explained by the shared notice above this card. */}
							<div className="flex items-center gap-2 text-sm">
								{isConnectionActive ? (
									<CheckIcon className="size-4 text-success" aria-hidden />
								) : (
									<CircleAlertIcon className="size-4 text-muted-foreground" aria-hidden />
								)}
								<span>
									Outline {stateLabel}
									{hasText(connectionLabel) ? ` · ${connectionLabel}` : ""}
								</span>
							</div>

							<OutlineTokenPanel
								tokenStatus={tokenStatus}
								loading={tokenState?.status === "loading"}
							/>

							{isConnectionActive ? (
								<ReplaceOutlineKeyForm
									pending={replaceTokenPending}
									error={replaceTokenError}
									onReplace={onReplaceToken}
								/>
							) : (
								// The server stores a key only on an active connection.
								<p className="text-sm text-muted-foreground">
									You can replace the API key only while the Outline connection is active.
								</p>
							)}
						</>
					)}
					{!connected &&
						(notEnabled ? (
							<WorkspaceIntegrationNotEnabled displayName="Outline" doc="outlineIntegration" />
						) : (
							<FieldGroup>
								<Field invalid={serverUrlInvalid}>
									<FieldLabel>Server URL</FieldLabel>
									<Input
										value={serverUrl}
										disabled={connectPending}
										onChange={(e) => setServerUrl(e.target.value)}
										// Placeholder, never a default value: a prefilled cloud URL would ship a
										// self-hoster's token to Outline Cloud if they only pasted the token.
										placeholder={CLOUD_SERVER_URL}
										autoComplete="off"
									/>
									<FieldDescription>
										Your Outline host. Use <code>{CLOUD_SERVER_URL}</code> for Outline Cloud, or
										your self-hosted URL.
									</FieldDescription>
									{serverUrlInvalid && <FieldError match>Enter an https:// URL.</FieldError>}
								</Field>

								<Field>
									<FieldLabel>API token</FieldLabel>
									<Input
										type="password"
										value={token}
										disabled={connectPending}
										onChange={(e) => setToken(e.target.value)}
										placeholder="ol_api_…"
										autoComplete="off"
									/>
									<FieldDescription>
										Create it in Outline under <em>Settings → API Keys</em>.
									</FieldDescription>
								</Field>

								{hasText(errorMessage) && (
									<div role="alert" className="text-sm font-normal text-destructive">
										{errorMessage}
									</div>
								)}

								<Button
									pending={connectPending}
									onClick={() => onConnect({ serverUrl: serverUrl.trim(), token: token.trim() })}
									disabled={!canConnect}
									className="w-full"
								>
									{connectPending ? "Connecting…" : "Connect Outline"}
								</Button>
							</FieldGroup>
						))}
				</CardContent>

				{disconnectTarget && (
					// Disconnect is a destructive lifecycle action, so it stands alone in its own footer —
					// never on the same row as Sync-now, which lives in the header above.
					<CardFooter className="justify-end">
						<Button
							ref={keepFocusOnPage}
							variant="destructive-outline"
							size="sm"
							onClick={() => setConfirming(disconnectTarget)}
							pending={disconnectPending}
						>
							{disconnectPending ? "Disconnecting…" : "Disconnect Outline…"}
						</Button>
					</CardFooter>
				)}
			</Card>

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
						<AlertDialogTitle>Disconnect Outline?</AlertDialogTitle>
						<AlertDialogDescription>
							Hephaestus stops syncing Outline and erases every mirrored document for this
							workspace. Documents in Outline itself are not affected. You cannot undo this. To use
							a new API key, cancel and use Replace API key instead.
						</AlertDialogDescription>
					</AlertDialogHeader>
					<AlertDialogFooter>
						<AlertDialogCancel disabled={disconnectPending}>Cancel</AlertDialogCancel>
						<AlertDialogAction
							ref={keepFocusOnPage}
							variant="destructive"
							pending={disconnectPending}
							onClick={() => {
								setConfirming(undefined);
								if (confirming) {
									onDisconnect(confirming);
								}
							}}
						>
							{disconnectPending ? "Disconnecting…" : "Disconnect Outline"}
						</AlertDialogAction>
					</AlertDialogFooter>
				</AlertDialogContent>
			</AlertDialog>
		</div>
	);
}

interface OutlineTokenPanelProps {
	tokenStatus?: OutlineTokenStatus;
	loading: boolean;
}

/**
 * The state of the stored API key. Outline keys cannot rotate themselves through the API, so the most this can do
 * is warn early. Rejection and imminent expiry both silently kill the mirror, so both are alerts, not muted text.
 */
function OutlineTokenPanel({ tokenStatus, loading }: OutlineTokenPanelProps) {
	const now = useNow();
	if (loading) {
		return <Skeleton className="h-5 w-64" />;
	}
	if (!tokenStatus) {
		return null;
	}

	if (!tokenStatus.accepted) {
		return (
			<Alert variant="destructive">
				<TriangleAlertIcon />
				<AlertTitle>Outline no longer accepts this key</AlertTitle>
				<AlertDescription>
					Syncing is stopped until you store a working API key. Create a new key in Outline under{" "}
					<strong>Settings → API Keys</strong>, then enter it under <strong>Replace API key</strong>
					. Your collections and mirrored documents stay.
				</AlertDescription>
			</Alert>
		);
	}

	const expiresAt = asDate(tokenStatus.expiresAt);
	const lastActiveAt = asDate(tokenStatus.lastActiveAt);
	// A scoped key (or one owned by a user who cannot see it) cannot list itself, so Outline accepts
	// the token while telling us nothing about it. Say only what we know.
	const hasMetadata =
		tokenStatus.name != null ||
		tokenStatus.last4 != null ||
		expiresAt != null ||
		lastActiveAt != null;

	const daysLeft = expiresAt ? differenceInCalendarDays(expiresAt, new Date(now)) : undefined;
	const expiringSoon = daysLeft != null && daysLeft <= EXPIRY_WARNING_DAYS;

	return (
		<div className="space-y-2">
			<div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-sm text-muted-foreground">
				<span className="flex items-center gap-1.5">
					<KeyRoundIcon className="size-4 text-success" aria-hidden />
					Outline accepts this key
				</span>
				{hasMetadata && (hasText(tokenStatus.name) || hasText(tokenStatus.last4)) && (
					<span>
						{tokenStatus.name ?? "API key"}
						{hasText(tokenStatus.last4) ? ` (…${tokenStatus.last4})` : ""}
					</span>
				)}
				{lastActiveAt && (
					<span>
						Last used <RelativeTime value={lastActiveAt} />
					</span>
				)}
				{hasMetadata && !expiresAt && <span>Never expires</span>}
				{expiresAt && !expiringSoon && (
					<span>
						Expires in {daysLeft} day{daysLeft === 1 ? "" : "s"} (on{" "}
						{format(expiresAt, "d MMM yyyy")})
					</span>
				)}
			</div>

			{expiresAt && expiringSoon && (
				<Alert variant="warning">
					<TriangleAlertIcon />
					<AlertTitle>
						{daysLeft <= 0
							? `This API key expired on ${format(expiresAt, "d MMM yyyy")}`
							: `This API key expires in ${daysLeft} day${daysLeft === 1 ? "" : "s"} (on ${format(expiresAt, "d MMM yyyy")})`}
					</AlertTitle>
					<AlertDescription>
						Outline API keys cannot be rotated through the API. Create a new key in Outline under{" "}
						<strong>Settings → API Keys</strong> and enter it under <strong>Replace API key</strong>{" "}
						before this one expires. The mirror stops the moment it expires.
					</AlertDescription>
				</Alert>
			)}
		</div>
	);
}

interface ReplaceOutlineKeyFormProps {
	pending: boolean;
	error?: string;
	onReplace: (token: string) => Promise<boolean>;
}

/**
 * A new key for the existing connection. The connection, its collections and its mirrored documents
 * stay, which Disconnect would erase.
 */
function ReplaceOutlineKeyForm({ pending, error, onReplace }: ReplaceOutlineKeyFormProps) {
	const [token, setToken] = useState("");
	return (
		<form
			className="space-y-3"
			onSubmit={(event) => {
				event.preventDefault();
				if (!hasText(token.trim()) || pending) {
					return;
				}
				void onReplace(token.trim()).then((replaced) => {
					if (replaced) {
						setToken("");
					}
				});
			}}
		>
			<Field invalid={error !== undefined}>
				<FieldLabel>Replace API key</FieldLabel>
				<Input
					type="password"
					autoComplete="new-password"
					value={token}
					disabled={pending}
					onChange={(event) => setToken(event.target.value)}
					placeholder="ol_api_…"
				/>
				<FieldDescription>
					Create the key in Outline under <em>Settings → API Keys</em>, with the same team as the
					current one. The connection, its collections and mirrored documents stay. Revoke the old
					key in Outline after Hephaestus accepts the new one.
				</FieldDescription>
				{hasText(error) && <FieldError match>{error}</FieldError>}
			</Field>
			<Button type="submit" variant="outline" pending={pending} disabled={!hasText(token.trim())}>
				{pending ? "Replacing key…" : "Replace key"}
			</Button>
		</form>
	);
}
