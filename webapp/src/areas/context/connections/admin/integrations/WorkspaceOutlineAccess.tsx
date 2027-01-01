import { differenceInCalendarDays, format } from "date-fns";
import { CircleAlertIcon, KeyRoundIcon, TriangleAlertIcon } from "lucide-react";
import { type Ref as ReactRef, useRef, useState } from "react";
import type { LoadState } from "@/lib/panel-state";

import type {
	ConnectionSummary,
	IntegrationNextAction,
	IntegrationNoActionReason,
	ConnectionTokenState,
} from "@/api/types.gen";
import { WorkspaceIntegrationErasing } from "@/areas/context/connections/admin/integrations/WorkspaceIntegrationErasing";
import { WorkspaceIntegrationNotEnabled } from "@/areas/context/connections/admin/integrations/WorkspaceIntegrationNotEnabled";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { Field, FieldDescription, FieldError, FieldGroup, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import {
	PasswordInput,
	PasswordInputControl,
	PasswordInputToggle,
} from "@/components/ui/password-input";
import { Skeleton } from "@/components/ui/skeleton";
import { asDate } from "@/lib/dates";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import { useNow } from "@/lib/hooks/use-now";
import { hasText } from "@/lib/text";

export interface OutlineConnectInput {
	serverUrl: string;
	apiKey: string;
}

export interface WorkspaceOutlineAccessProps {
	/** The address the same admin entered before confirming access. */
	initialServerUrl?: string;
	/** Absent until the workspace stores a connection. */
	connection?: Pick<ConnectionSummary, "state">;
	apiKeyStatus?: ConnectionTokenState;
	tokenState?: LoadState;
	checkConnection?: { pending: boolean; onCheck: () => void };
	connectPending?: boolean;
	/** A disconnect runs, so the key is not checked. */
	disconnectPending?: boolean;
	/** The caller reports a refusal in a toast if the form has gone away. */
	connectFormRef?: ReactRef<HTMLFormElement>;
	errorMessage?: string;
	/** What the server offers next. Without a connection, the connect form shows only for `CONNECT`. */
	nextAction?: IntegrationNextAction;
	noActionReason?: IntegrationNoActionReason;
	onConnect: (input: OutlineConnectInput) => void;
	/** A problem of the connection asks for a new key, so the form stands open. */
	mustReplace?: boolean;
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

const OUTLINE_ACCESS_ID = "outline-access";
/**
 * Takes the focus when a disconnect removes the sections of the connection. The level then shows
 * this section for a new connection, and the id carries over, so the focus lands on Connect Outline.
 */
export const OUTLINE_HEADING_ID = `${OUTLINE_ACCESS_ID}-title`;

/**
 * The access of Outline: a server address and an API key that an admin pastes. Without a connection
 * it is the form that connects. With one, it shows whether Outline accepts the key, checks it and
 * replaces it. `WorkspaceConnectionDisconnect` holds the way out.
 */
export function WorkspaceOutlineAccess({
	initialServerUrl,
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
	mustReplace = false,
	replaceTokenPending = false,
	replaceTokenError,
	onReplaceToken,
}: WorkspaceOutlineAccessProps) {
	// The heading takes the focus when a disconnect removes the section that held it.
	const heading = useRef<HTMLHeadingElement>(null);
	const notEnabled = noActionReason === "NOT_ENABLED";
	const unavailable = noActionReason === "APP_UNAVAILABLE";

	if (connection !== undefined) {
		// The notice of the level says that Outline is unavailable, and nothing here can repair it.
		return unavailable ? null : (
			<StoredOutlineKey
				active={connection.state === "ACTIVE" && !notEnabled}
				notEnabled={notEnabled}
				apiKeyStatus={apiKeyStatus}
				tokenState={tokenState}
				checkConnection={checkConnection}
				disconnectPending={disconnectPending}
				mustReplace={mustReplace}
				pending={replaceTokenPending}
				error={replaceTokenError}
				onReplace={onReplaceToken}
			/>
		);
	}
	return (
		<Section
			id={OUTLINE_ACCESS_ID}
			level={3}
			headingRef={heading}
			// Only a workspace that can connect is told to.
			title={nextAction === "CONNECT" ? "Connect Outline" : "Outline is not connected"}
			description="Choose which collections to import after you connect. Each member links their Outline account with OAuth so Hephaestus can check which documents they can read."
		>
			<div className="max-w-2xl space-y-4">
				{notEnabled && (
					<WorkspaceIntegrationNotEnabled displayName="Outline" doc="outlineIntegration" />
				)}
				{noActionReason === "ERASING" && <WorkspaceIntegrationErasing />}
				{nextAction === "CONNECT" && (
					<ConnectOutlineForm
						initialServerUrl={initialServerUrl}
						pending={connectPending}
						formRef={connectFormRef}
						errorMessage={errorMessage}
						onConnect={onConnect}
					/>
				)}
			</div>
		</Section>
	);
}

interface StoredOutlineKeyProps extends Pick<
	WorkspaceOutlineAccessProps,
	"apiKeyStatus" | "tokenState" | "checkConnection"
> {
	/** The server stores a key only on an active connection of an enabled tool. */
	active: boolean;
	notEnabled: boolean;
	disconnectPending: boolean;
	mustReplace: boolean;
	pending: boolean;
	error?: string;
	onReplace: (token: string) => Promise<boolean>;
}

/**
 * The stored key: whether Outline accepts it, the check, and its replacement. A key that works is
 * one row, and the form opens on request. A key that waits for the admin shows the form.
 */
function StoredOutlineKey({
	active,
	notEnabled,
	apiKeyStatus,
	tokenState,
	checkConnection,
	disconnectPending,
	mustReplace,
	pending,
	error,
	onReplace,
}: StoredOutlineKeyProps) {
	const [token, setToken] = useState("");
	// A write that runs or failed at mount shows its form.
	const [asked, setAsked] = useState(pending || error !== undefined);
	// The form leaves when the replacement is stored, and the focus goes to the button that opens it again.
	const toggle = useRef<HTMLButtonElement>(null);
	const heading = useRef<HTMLHeadingElement>(null);
	const afterForm = () => toggle.current ?? document.getElementById(OUTLINE_HEADING_ID);
	const inputLeaves = useFocusOnLeave(afterForm);
	const submitLeaves = useFocusOnLeave(afterForm);
	const required = mustReplace || apiKeyStatus?.accepted === false;
	const open = active && (required || asked);
	return (
		<Section
			id={OUTLINE_ACCESS_ID}
			level={3}
			headingRef={heading}
			title="API key"
			actions={
				active && !required ? (
					// One button, so that focus stays on it while the form opens and closes.
					<Button
						ref={toggle}
						variant="outline"
						size="sm"
						disabled={pending}
						onClick={() => {
							setToken("");
							setAsked(!open);
						}}
					>
						{open ? "Cancel" : "Replace key"}
					</Button>
				) : undefined
			}
		>
			<div className="max-w-2xl space-y-4">
				<OutlineTokenPanel apiKeyStatus={apiKeyStatus} loading={tokenState?.status === "loading"} />
				{tokenState?.status === "error" && (
					<QueryErrorAlert title="Couldn’t check the Outline API key" {...tokenState} />
				)}
				{active && checkConnection && (
					<div>
						<Button
							type="button"
							variant="outline"
							pending={checkConnection.pending}
							disabled={pending || disconnectPending}
							onClick={checkConnection.onCheck}
						>
							{checkConnection.pending ? "Checking…" : "Check connection"}
						</Button>
					</div>
				)}
				{open && (
					<form
						className="space-y-4"
						onSubmit={(event) => {
							event.preventDefault();
							if (!hasText(token.trim()) || pending) {
								return;
							}
							void onReplace(token.trim()).then((replaced) => {
								if (replaced) {
									setToken("");
									setAsked(false);
								}
							});
						}}
					>
						<Field invalid={error !== undefined}>
							<FieldLabel>New API key</FieldLabel>
							<PasswordInput
								autoComplete="off"
								value={token}
								disabled={pending}
								onValueChange={setToken}
							>
								<PasswordInputControl ref={inputLeaves} placeholder="ol_api_…" />
								<PasswordInputToggle aria-label="Show API key" />
							</PasswordInput>
							<FieldDescription>
								Create the key in Outline under <em>Settings → API keys</em>, in the same Outline
								workspace as the current one. The connection, its collections and mirrored documents
								stay. Revoke the old key in Outline after Hephaestus accepts the new one.
							</FieldDescription>
							{hasText(error) && <FieldError match>{error}</FieldError>}
						</Field>
						<Button
							ref={submitLeaves}
							type="submit"
							pending={pending}
							disabled={!hasText(token.trim())}
							// A form that stands open stays until the connection is read again, and the stored
							// key empties its field. The button keeps the focus, so it does not fall to the drawer.
							focusableWhenDisabled
						>
							{pending ? "Replacing key…" : "Replace key"}
						</Button>
					</form>
				)}
				{active && (
					// Nothing tells Hephaestus that a server moved, so the way to follow it always shows.
					<Collapsible>
						<CollapsibleSummary>Does your Outline have a new address?</CollapsibleSummary>
						<CollapsibleContent>
							<p className="text-sm text-muted-foreground">
								First ask your instance operator to approve the new address and to keep the old one
								approved. Then disconnect Outline and connect again at the new address. The
								disconnect erases the mirrored documents, the list of collections, and the Checks,
								Findings and feedback that came from the documents. It also erases the answers from
								Hephaestus that used them. You can connect again after Hephaestus has tried to
								remove its webhook from the old address. This can take up to an hour.
							</p>
						</CollapsibleContent>
					</Collapsible>
				)}
				{!active && !notEnabled && (
					// The server stores a key only on an active connection.
					<p className="text-sm text-muted-foreground">
						You can replace the API key only while the Outline connection is active.
					</p>
				)}
				{notEnabled && (
					<WorkspaceIntegrationNotEnabled displayName="Outline" doc="outlineIntegration" />
				)}
			</div>
		</Section>
	);
}

interface ConnectOutlineFormProps {
	initialServerUrl?: string;
	pending: boolean;
	formRef?: ReactRef<HTMLFormElement>;
	errorMessage?: string;
	onConnect: (input: OutlineConnectInput) => void;
}

/** The form holds what the admin types, so a key never outlives the step that it was typed for. */
function ConnectOutlineForm({
	initialServerUrl = "",
	pending,
	formRef,
	errorMessage,
	onConnect,
}: ConnectOutlineFormProps) {
	const [serverUrl, setServerUrl] = useState(initialServerUrl);
	const [token, setToken] = useState("");
	const serverUrlInvalid = serverUrl.length > 0 && !HTTPS_URL.test(serverUrl.trim());
	const canConnect = HTTPS_URL.test(serverUrl.trim()) && token.trim().length > 0 && !pending;
	return (
		<form
			ref={formRef}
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
						disabled={pending}
						onChange={(e) => setServerUrl(e.target.value)}
						// Placeholder, never a default value: a prefilled cloud URL would ship a
						// self-hoster's key to Outline Cloud if they only pasted the key.
						placeholder={CLOUD_SERVER_URL}
						autoComplete="off"
					/>
					<FieldDescription>
						Your Outline host. Use <code>{CLOUD_SERVER_URL}</code> for Outline Cloud, or your
						self-hosted URL.
					</FieldDescription>
					{serverUrlInvalid && <FieldError match>Enter an https:// URL.</FieldError>}
				</Field>

				<Field>
					<FieldLabel>API key</FieldLabel>
					<PasswordInput
						value={token}
						disabled={pending}
						onValueChange={setToken}
						autoComplete="off"
					>
						<PasswordInputControl placeholder="ol_api_…" />
						<PasswordInputToggle aria-label="Show API key" />
					</PasswordInput>
					<FieldDescription>
						In Outline, sign in with a dedicated account. Open <em>Settings → API keys</em> and
						create a key.
					</FieldDescription>
					<Collapsible>
						<CollapsibleSummary>Which permissions does the key need?</CollapsibleSummary>
						<CollapsibleContent>
							<ul className="list-disc space-y-2 ps-5 text-sm text-muted-foreground">
								<li>To check the connection, allow access to the account and team.</li>
								<li>
									To show documents in Work, allow read access to collections, documents, comments,
									revisions and attachments.
								</li>
								<li>
									To check who can read each document, allow Hephaestus to list document users,
									collection members and group members.
								</li>
								<li>
									To receive changes between syncs, allow Hephaestus to manage webhook
									subscriptions.
								</li>
								<li>
									For Reviews on the document, allow Hephaestus to create, edit and delete its own
									comments and add or remove reactions. Turn on Reviews after you connect.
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

				<div>
					<Button type="submit" pending={pending} disabled={!canConnect}>
						{pending ? "Connecting…" : "Connect Outline"}
					</Button>
				</div>
			</FieldGroup>
		</form>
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
					<strong>Settings → API keys</strong>, then enter it as <strong>New API key</strong>. Your
					collections and mirrored documents stay.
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
						<strong>Settings → API keys</strong> and select <strong>Replace key</strong> before this
						one expires. The mirror stops the moment it expires.
					</AlertDescription>
				</Alert>
			)}
		</div>
	);
}
