import {
	ConfirmAccessDialog,
	type ConfirmAccessDialogProps,
} from "@/components/patterns/access/ConfirmAccessDialog";
import { ApprovalPage } from "@/components/patterns/page/ApprovalPage";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import {
	Field,
	FieldContent,
	FieldDescription,
	FieldGroup,
	FieldLabel,
	FieldLegend,
	FieldSet,
} from "@/components/ui/field";
import { Skeleton } from "@/components/ui/skeleton";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";

/** What the consent page knows about the client's request, as the server answers it. */
export interface McpConsentRequestView {
	clientHost: string;
	clientName: string;
	redirectHost: string;
	loopbackRedirect: boolean;
	workspaceName: string;
	scopes: string[];
	currentScopes?: string[];
	refusal?: McpConsentRefusal;
	/** The workspace's admin passkey policy asks the account to confirm with a passkey before it allows. */
	passkeyRequired: boolean;
}

export type McpConsentRefusal = "NOT_ADMIN" | "PASSKEY_RECOVERY_PENDING";

/**
 * The passkey confirmation that Allow runs first when the request needs one: `confirm` asks for the
 * account's passkey and names why the last attempt failed, `add` means the account has none yet, and
 * `unsupported` means this browser cannot use one.
 */
export type McpConsentPasskey =
	| { status: "confirm"; error?: string }
	| { status: "add"; onAdd: () => void }
	| { status: "unsupported" };

export type McpAuthorizationError =
	| "INVALID_CLIENT"
	| "INVALID_CLIENT_METADATA"
	| "INVALID_REDIRECT_URI";

export type McpConsentState =
	| { status: "loading" }
	| { status: "error"; message: string; onRetry: () => void }
	| { status: "gone" }
	| { status: "invalid"; reason: McpAuthorizationError }
	| {
			status: "ready";
			request: McpConsentRequestView;
			/** The requested scopes that the account allows. */
			chosenScopes: string[];
			onScopeChange: (scope: string, chosen: boolean) => void;
			/** Present when the request needs a passkey and the account can allow it. */
			passkey?: McpConsentPasskey;
			pending?: "passkey" | "approve" | "refuse";
			onApprove: () => void;
			onRefuse: () => void;
	  };

export interface McpConsentPageProps {
	state: McpConsentState;
	/** Approving grants access, so the server can ask for a recent sign-in first. */
	confirmAccess?: ConfirmAccessDialogProps;
}

const SCOPE_WORDS: Record<string, { label: string; description: string }> = {
	"practices:read": {
		label: "Read practices",
		description:
			"See this workspace’s practices, review settings and members, with their names and provider logins. Read its reviews: the work, who asked for each one, the cost, the observations and the output of the steps, which can quote code. Read the feedback shared with people, and the answers that workspace admins can read.",
	},
	"practices:write": {
		label: "Change practices",
		description:
			"Save and edit drafts. Change when reviews of a practice in use start, its line notes and most of its guidance directly. Stop, resume and remove practices, set feedback modes, choose the repositories and people that Hephaestus reviews, and pause feedback. Try practices on work and read what a trial found. This includes reading practices.",
	},
	"practices:publish": {
		label: "Publish and use practice versions",
		description:
			"Publish a draft, even without a test, and choose which version Hephaestus uses for new reviews. Add practices and groups from the catalog, accept or decline catalog updates, and reset practices to the catalog.",
	},
};

const REFUSALS: Record<McpConsentRefusal, string> = {
	NOT_ADMIN: "You are not an admin of this workspace. Only an admin or owner can connect a client.",
	PASSKEY_RECOVERY_PENDING:
		"Your passkey recovery is not finished. Finish it in your passkey settings, then connect the client again.",
};

const INVALID: Record<McpAuthorizationError, string> = {
	INVALID_CLIENT: "The client did not identify itself with a client metadata document.",
	INVALID_CLIENT_METADATA: "The client’s metadata document could not be read or is not valid.",
	INVALID_REDIRECT_URI:
		"The client asked to send you to an address that its metadata document does not list.",
};

/**
 * The page where an account lets an MCP client act in one workspace. The host comes first because the
 * client cannot choose it; the client's own name is plain text below it.
 */
export function McpConsentPage({ state, confirmAccess }: McpConsentPageProps) {
	return (
		<>
			<ApprovalPage title="Connect an MCP client" loading={state.status === "loading"}>
				<AlertRegion>{state.status === "gone" && <Body state={state} />}</AlertRegion>
				{state.status !== "gone" && <Body state={state} />}
			</ApprovalPage>
			{confirmAccess !== undefined && <ConfirmAccessDialog {...confirmAccess} />}
		</>
	);
}

function Body({ state }: Pick<McpConsentPageProps, "state">) {
	const keepFocusOnPage = useFocusOnLeave("main-content");
	switch (state.status) {
		case "loading": {
			return <Skeleton className="h-48 w-full" />;
		}
		case "error": {
			return (
				<Alert variant="destructive">
					<AlertTitle>We could not load this request</AlertTitle>
					<AlertDescription>
						<p>{state.message}</p>
						<Button
							ref={keepFocusOnPage}
							variant="outline"
							className="mt-2"
							onClick={state.onRetry}
						>
							Retry
						</Button>
					</AlertDescription>
				</Alert>
			);
		}
		case "gone": {
			return (
				<Alert>
					<AlertTitle>This request has expired</AlertTitle>
					<AlertDescription>
						It was answered already, or it waited longer than 10 minutes. Start the client’s sign-in
						again.
					</AlertDescription>
				</Alert>
			);
		}
		case "invalid": {
			return (
				<Alert variant="destructive">
					<AlertTitle>This client cannot connect</AlertTitle>
					<AlertDescription>{INVALID[state.reason]}</AlertDescription>
				</Alert>
			);
		}
		case "ready": {
			return <Request {...state} />;
		}
	}
}

function Request({
	request,
	chosenScopes,
	onScopeChange,
	passkey,
	pending,
	onApprove,
	onRefuse,
}: Extract<McpConsentState, { status: "ready" }>) {
	const { refusal, currentScopes = [] } = request;
	const keepFocusOnPage = useFocusOnLeave("main-content");
	const canAllow =
		refusal === undefined &&
		chosenScopes.length > 0 &&
		(passkey === undefined || passkey.status === "confirm");
	return (
		<div data-agent-hidden className="space-y-4 wrap-anywhere">
			<DescriptionList variant="compact">
				<DescriptionListRow label="Client host">
					<bdi className="font-medium">{request.clientHost}</bdi>
				</DescriptionListRow>
				<DescriptionListRow label="Name supplied by the client">
					<bdi>{request.clientName}</bdi>
				</DescriptionListRow>
				<DescriptionListRow label="Workspace">{request.workspaceName}</DescriptionListRow>
				<DescriptionListRow label="Return to">
					<bdi>{request.redirectHost}</bdi>
				</DescriptionListRow>
				{currentScopes.length > 0 && (
					<DescriptionListRow label="Current permissions">
						{currentScopes.map((scope) => SCOPE_WORDS[scope]?.label ?? scope).join(", ")}
					</DescriptionListRow>
				)}
			</DescriptionList>
			{currentScopes.length > 0 && (
				<p className="text-sm text-muted-foreground">
					This list combines permissions from your connections to this client in this workspace.
					Different installations can have different permissions. The new connection gets only the
					permissions you select below.
				</p>
			)}
			<FieldSet>
				<FieldLegend>
					{currentScopes.length > 0
						? "Requested permissions"
						: "Choose permissions for this client"}
				</FieldLegend>
				<FieldGroup className="gap-3">
					{request.scopes.map((scope) => {
						const words = SCOPE_WORDS[scope];
						// Changing practices includes reading them, so the box cannot say otherwise.
						const included = scope === "practices:read" && chosenScopes.includes("practices:write");
						return (
							<Field key={scope} orientation="horizontal">
								<Checkbox
									checked={included || chosenScopes.includes(scope)}
									disabled={included || refusal !== undefined || pending !== undefined}
									onCheckedChange={(chosen) => onScopeChange(scope, chosen)}
								/>
								<FieldContent>
									<FieldLabel>
										{words?.label ?? scope}
										{currentScopes.length > 0 && !currentScopes.includes(scope) && " (new)"}
									</FieldLabel>
									{words !== undefined && <FieldDescription>{words.description}</FieldDescription>}
								</FieldContent>
							</Field>
						);
					})}
				</FieldGroup>
			</FieldSet>
			<div aria-live="polite">
				{chosenScopes.length === 0 && (
					<p className="text-sm">Choose at least one permission or select Deny.</p>
				)}
			</div>
			<p className="text-sm text-muted-foreground">
				This access never covers a person’s conversation with Hephaestus, an answer that is closed
				to workspace admins, or a secret. Access ends after 90 days of inactivity or when an admin
				disconnects the client.
			</p>
			{request.loopbackRedirect && (
				<Alert>
					<AlertTitle>The client runs on this computer</AlertTitle>
					<AlertDescription>
						Only allow access if you started this sign-in. A local program will receive your answer.
					</AlertDescription>
				</Alert>
			)}
			{refusal !== undefined && (
				<Alert variant="destructive">
					<AlertTitle>You cannot allow this client</AlertTitle>
					<AlertDescription>{REFUSALS[refusal]}</AlertDescription>
				</Alert>
			)}
			{refusal === undefined && passkey !== undefined && (
				<PasskeyStep passkey={passkey} pending={pending === "passkey"} />
			)}
			<div className="flex flex-wrap gap-2">
				{passkey?.status === "add" && (
					<Button ref={keepFocusOnPage} onClick={passkey.onAdd} disabled={pending !== undefined}>
						Add a passkey
					</Button>
				)}
				{/* A refusal can arrive after a press on Allow. A native `disabled` would drop the focus of that press. */}
				<Button
					ref={keepFocusOnPage}
					className={refusal === undefined ? undefined : "opacity-50"}
					focusableWhenDisabled={refusal !== undefined}
					onClick={onApprove}
					pending={pending === "passkey" || pending === "approve"}
					disabled={pending !== undefined || !canAllow}
				>
					{passkey === undefined ? "Allow" : "Confirm with passkey and allow"}
				</Button>
				<Button
					ref={keepFocusOnPage}
					variant="outline"
					onClick={onRefuse}
					pending={pending === "refuse"}
					disabled={pending !== undefined}
				>
					Deny
				</Button>
			</div>
		</div>
	);
}

function PasskeyStep({ passkey, pending }: { passkey: McpConsentPasskey; pending: boolean }) {
	return (
		<div className="space-y-2">
			<Alert>
				<AlertTitle>A passkey is required here</AlertTitle>
				<AlertDescription>
					{passkey.status === "add"
						? "Add a passkey in your settings first. Then start the client’s sign-in again and confirm with it."
						: "Admin changes here need your passkey, so confirm with it to allow this client."}
				</AlertDescription>
			</Alert>
			{passkey.status === "unsupported" && (
				<Alert variant="destructive">
					<AlertTitle>This browser cannot use passkeys</AlertTitle>
					<AlertDescription>
						Open this page in a current browser on a device that holds one of your passkeys.
					</AlertDescription>
				</Alert>
			)}
			{/* The one announcer of the confirmation: it exists before a message lands in it. */}
			<div aria-live="polite" aria-atomic="true">
				{pending && <p className="text-sm text-muted-foreground">Waiting for your passkey…</p>}
				{!pending && passkey.status === "confirm" && passkey.error !== undefined && (
					<Alert role="none" variant="destructive">
						<AlertTitle>Your passkey did not confirm</AlertTitle>
						<AlertDescription>{passkey.error}</AlertDescription>
					</Alert>
				)}
			</div>
		</div>
	);
}
