import { differenceInCalendarDays, format } from "date-fns";
import { CheckIcon, CircleAlertIcon, KeyRoundIcon, TriangleAlertIcon } from "lucide-react";
import { type Ref as ReactRef, useState } from "react";
import { isVisibleReference } from "@/lib/item-reference";
import type { LoadState } from "@/lib/panel-state";

import type {
	ConnectionSummary,
	DisconnectEffects,
	IntegrationNextAction,
	IntegrationNoActionReason,
	ConnectionTokenState,
} from "@/api/types.gen";
import { DisconnectDialog } from "@/areas/connections/admin/integrations/DisconnectDialog";
import { WorkspaceIntegrationErasing } from "@/areas/connections/admin/integrations/WorkspaceIntegrationErasing";
import { WorkspaceIntegrationNotEnabled } from "@/areas/connections/admin/integrations/WorkspaceIntegrationNotEnabled";
import type { DisconnectTarget } from "@/areas/connections/lib/disconnect-target";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import {
	Card,
	CardContent,
	CardDescription,
	CardFooter,
	CardHeader,
	CardTitle,
} from "@/components/ui/card";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { Field, FieldDescription, FieldError, FieldGroup, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import {
	PasswordInput,
	PasswordInputControl,
	PasswordInputToggle,
} from "@/components/ui/password-input";
import { Skeleton } from "@/components/ui/skeleton";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { useNow } from "@/hooks/use-now";
import { ItemReference } from "@/integrations/items/ItemReference";
import { asDate } from "@/lib/dates";
import { hasText } from "@/lib/text";

export interface OutlineConnectInput {
	serverUrl: string;
	apiKey: string;
}

export interface OutlineConnectCardProps {
	/** The address the same admin entered before confirming access. */
	initialServerUrl?: string;
	connection?: Pick<ConnectionSummary, "displayName" | "reference" | "state">;
	apiKeyStatus?: ConnectionTokenState;
	tokenState?: LoadState;
	checkConnection?: { pending: boolean; onCheck: () => void };
	connectPending?: boolean;
	disconnectPending?: boolean;
	/** The caller reports a refusal in a toast if the form has gone away. */
	connectFormRef?: ReactRef<HTMLFormElement>;
	errorMessage?: string;
	/** What the server offers next. A disconnected card shows its connect form only for `CONNECT`. */
	nextAction?: IntegrationNextAction;
	noActionReason?: IntegrationNoActionReason;
	onConnect: (input: OutlineConnectInput) => void;
	/** Absent while there is nothing to disconnect. */
	disconnectTarget?: DisconnectTarget;
	disconnectEffects?: DisconnectEffects;
	/** The caller reports the outcome. The confirmation closes before it is known. */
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
export const OUTLINE_HEADING_ID = "outline-connection-heading";

/**
 * The Outline lifecycle card — the one piece with no SCM/Slack analogue, because Outline is an
 * API-key paste rather than an OAuth install.
 *
 * When disconnected it is the connect form (server URL + API key). When connected it names the
 * linked instance and shows the stored key's health plus a guarded disconnect; the connection plane
 * itself — health, freshness, webhook diagnostics, running-job progress and the Sync/Cancel controls —
 * lives in the shared `WorkspaceSyncStatusHeader` above this card, and which collections are mirrored is
 * managed in the list of collections below it. Pure presentation.
 */
export function OutlineConnectCard({
	initialServerUrl = "",
	connection,
	apiKeyStatus,
	tokenState,
	checkConnection,
	connectPending = false,
	disconnectPending = false,
	connectFormRef,
	errorMessage,
	nextAction,
	noActionReason,
	onConnect,
	disconnectTarget,
	disconnectEffects,
	onDisconnect,
	replaceTokenPending = false,
	replaceTokenError,
	onReplaceToken,
}: OutlineConnectCardProps) {
	const [serverUrl, setServerUrl] = useState(initialServerUrl);
	const [token, setToken] = useState("");
	const notEnabled = noActionReason === "NOT_ENABLED";
	const unavailable = noActionReason === "APP_UNAVAILABLE";
	const connected = connection !== undefined;
	const connectionState = connection?.state;
	const connectionLabel = isVisibleReference(connection?.reference)
		? connection.displayName
		: undefined;
	const isConnectionActive = connectionState === "ACTIVE" && !notEnabled && !unavailable;
	const status = connectionState === "ACTIVE" ? "connected" : "status unknown";
	const stateLabel = unavailable ? "paused" : status;
	const [confirming, setConfirming] = useState<DisconnectTarget | null>(null);
	const keepFocusOnPage = useFocusOnLeave(OUTLINE_HEADING_ID);

	const { serverUrlInvalid, canConnect } = connectionForm(serverUrl, token, connectPending);
	return (
		<div className="space-y-6">
			<Card>
				<CardHeader>
					<CardTitle
						id={OUTLINE_HEADING_ID}
						tabIndex={-1}
						render={<h2>{connected ? "Outline connection" : "Connect Outline"}</h2>}
					/>
					{!connected && (
						<CardDescription>
							Choose which collections to import after you connect. Each member links their Outline
							account with OAuth so Hephaestus can check which documents they can read.
						</CardDescription>
					)}
				</CardHeader>

				<CardContent className="space-y-4">
					{connected && (
						<>
							<ItemReference to={connection.reference} level="placed" interactive={false} />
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

							{!unavailable && (
								<OutlineTokenPanel
									apiKeyStatus={apiKeyStatus}
									loading={tokenState?.status === "loading"}
								/>
							)}
							{isConnectionActive && checkConnection && (
								<Button
									type="button"
									variant="outline"
									pending={checkConnection.pending}
									disabled={replaceTokenPending || disconnectPending}
									onClick={checkConnection.onCheck}
								>
									{checkConnection.pending ? "Checking…" : "Check connection"}
								</Button>
							)}

							{isConnectionActive && (
								<ReplaceOutlineKeyForm
									pending={replaceTokenPending}
									error={replaceTokenError}
									onReplace={onReplaceToken}
								/>
							)}
							{isConnectionActive && disconnectTarget && (
								// Nothing tells Hephaestus that a server moved, so the way to follow it always shows.
								<p className="text-sm text-muted-foreground">
									If your Outline has a new address, first ask your instance operator to approve it
									and to keep the old one approved. Then disconnect Outline and connect again at the
									new address. The disconnect erases the mirrored documents, the list of
									collections, and the results and feedback that came from the documents. It also
									erases the answers from Hephaestus that used them. You can connect again after
									Hephaestus has tried to remove its webhook from the old address. This can take up
									to an hour.
								</p>
							)}
							{!isConnectionActive && !notEnabled && !unavailable && (
								// The server stores a key only on an active connection.
								<p className="text-sm text-muted-foreground">
									You can replace the API key only while the Outline connection is active.
								</p>
							)}
						</>
					)}
					{notEnabled && (
						<WorkspaceIntegrationNotEnabled displayName="Outline" doc="outlineIntegration" />
					)}
					{!connected && noActionReason === "ERASING" && <WorkspaceIntegrationErasing />}
					{!connected && nextAction === "CONNECT" && (
						<form
							ref={connectFormRef}
							onSubmit={(event) => {
								event.preventDefault();
								if (canConnect) {
									onConnect({ serverUrl: serverUrl.trim(), apiKey: token.trim() });
								}
							}}
						>
							<FieldGroup>
								<Field invalid={serverUrlInvalid}>
									<FieldLabel>Server URL</FieldLabel>
									<Input
										value={serverUrl}
										disabled={connectPending}
										onChange={(e) => setServerUrl(e.target.value)}
										// Placeholder, never a default value: a prefilled cloud URL would ship a
										// self-hoster's key to Outline Cloud if they only pasted the key.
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
									<FieldLabel>API key</FieldLabel>
									<PasswordInput
										value={token}
										disabled={connectPending}
										onValueChange={setToken}
										autoComplete="off"
									>
										<PasswordInputControl placeholder="ol_api_…" />
										<PasswordInputToggle aria-label="Show API key" />
									</PasswordInput>
									<FieldDescription>
										In Outline, sign in with a dedicated account. Open <em>Settings → API keys</em>{" "}
										and create a key.
									</FieldDescription>
									<Collapsible>
										<CollapsibleSummary>Which permissions does the key need?</CollapsibleSummary>
										<CollapsibleContent>
											<ul className="list-disc space-y-2 ps-5 text-sm text-muted-foreground">
												<li>To check the connection, allow access to the account and team.</li>
												<li>
													To show documents in Work, allow read access to collections, documents,
													comments, revisions and attachments.
												</li>
												<li>
													To check who can read each document, allow Hephaestus to list document
													users, collection members and group members.
												</li>
												<li>
													To receive changes between syncs, allow Hephaestus to manage webhook
													subscriptions.
												</li>
												<li>
													For Reviews on the document, allow Hephaestus to create, edit and delete
													its own comments and add or remove reactions. Turn on Reviews after you
													connect.
												</li>
											</ul>
										</CollapsibleContent>
									</Collapsible>
								</Field>

								<AlertRegion priority="assertive">
									{hasText(errorMessage) && (
										<Alert variant="destructive">
											<CircleAlertIcon aria-hidden />
											<AlertTitle>Couldn’t connect Outline</AlertTitle>
											<AlertDescription>{errorMessage}</AlertDescription>
										</Alert>
									)}
								</AlertRegion>

								<Button
									type="submit"
									pending={connectPending}
									disabled={!canConnect}
									className="w-full"
								>
									{connectPending ? "Connecting…" : "Connect Outline"}
								</Button>
							</FieldGroup>
						</form>
					)}
				</CardContent>

				{disconnectTarget && !notEnabled && (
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

			<DisconnectDialog
				target={confirming}
				tool="OUTLINE"
				effects={disconnectEffects}
				onConfirm={onDisconnect}
				onClose={() => setConfirming(null)}
			/>
		</div>
	);
}

interface OutlineTokenPanelProps {
	apiKeyStatus?: ConnectionTokenState;
	loading: boolean;
}

/**
 * The state of the stored API key. Outline keys cannot rotate themselves through the API, so the most this can do
 * is warn early. Rejection and imminent expiry both silently kill the mirror, so both are alerts, not muted text.
 */
function OutlineTokenPanel({ apiKeyStatus, loading }: OutlineTokenPanelProps) {
	const now = useNow();
	if (loading) {
		return <Skeleton className="h-5 w-64" />;
	}
	if (!apiKeyStatus) {
		return null;
	}

	if (!apiKeyStatus.accepted) {
		return (
			<Alert variant="destructive">
				<TriangleAlertIcon />
				<AlertTitle>Outline no longer accepts this key</AlertTitle>
				<AlertDescription>
					Syncing is stopped until you store a working API key. Create a new key in Outline under{" "}
					<strong>Settings → API keys</strong>, then enter it under <strong>Replace API key</strong>
					. Your collections and mirrored documents stay.
				</AlertDescription>
			</Alert>
		);
	}

	const expiresAt = asDate(apiKeyStatus.expiresAt);
	const lastActiveAt = asDate(apiKeyStatus.lastActiveAt);
	// A scoped key (or one owned by a user who cannot see it) cannot list itself, so Outline accepts
	// the key while telling us nothing about it. Say only what we know.
	const hasMetadata =
		apiKeyStatus.name != null ||
		apiKeyStatus.last4 != null ||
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
				{hasMetadata && (hasText(apiKeyStatus.name) || hasText(apiKeyStatus.last4)) && (
					<span>
						{apiKeyStatus.name ?? "API key"}
						{hasText(apiKeyStatus.last4) ? ` (…${apiKeyStatus.last4})` : ""}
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
						<strong>Settings → API keys</strong> and enter it under <strong>Replace API key</strong>{" "}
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
				<PasswordInput autoComplete="off" value={token} disabled={pending} onValueChange={setToken}>
					<PasswordInputControl placeholder="ol_api_…" />
					<PasswordInputToggle aria-label="Show API key" />
				</PasswordInput>
				<FieldDescription>
					Create the key in Outline under <em>Settings → API keys</em>, in the same Outline
					workspace as the current one. The connection, its collections and mirrored documents stay.
					Revoke the old key in Outline after Hephaestus accepts the new one.
				</FieldDescription>
				{hasText(error) && <FieldError match>{error}</FieldError>}
			</Field>
			<Button type="submit" variant="outline" pending={pending} disabled={!hasText(token.trim())}>
				{pending ? "Replacing key…" : "Replace key"}
			</Button>
		</form>
	);
}

function connectionForm(serverUrl: string, token: string, connectPending: boolean) {
	const serverUrlInvalid = serverUrl.length > 0 && !HTTPS_URL.test(serverUrl.trim());
	const canConnect = HTTPS_URL.test(serverUrl.trim()) && token.trim().length > 0 && !connectPending;

	return { serverUrlInvalid, canConnect };
}
