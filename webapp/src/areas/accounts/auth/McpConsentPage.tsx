import { useId } from "react";

import {
	ConfirmAccessDialog,
	type ConfirmAccessDialogProps,
} from "@/areas/accounts/auth/ConfirmAccessDialog";
import { HephaestusLogo } from "@/components/brand/HephaestusLogo";
import { useFocusOnLeave } from "@/components/common/use-focus-on-leave";
import { PageLayout } from "@/components/layout/PageLayout";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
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

/** What the consent page knows about the client's request, as the server answers it. */
export interface McpConsentRequestView {
	clientHost: string;
	clientName: string;
	redirectHost: string;
	loopbackRedirect: boolean;
	workspaceName: string;
	scopes: string[];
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
			"See this workspace’s practices, review settings, members’ provider logins and review status.",
	},
	"practices:write": {
		label: "Change practices",
		description:
			"Add, change and remove practices, set feedback modes, choose the repositories and people that Hephaestus reviews, and pause feedback. Try practices on work and read what a trial found. This includes reading practices.",
	},
	"plans:read": {
		label: "Read plans",
		description: "See this workspace’s Mentoring Plans.",
	},
	"plans:draft": {
		label: "Draft plans",
		description:
			"Write and change drafts of Mentoring Plans. The client cannot publish a plan. An admin does that here in the app.",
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
	const id = useId();
	return (
		<PageLayout className="max-w-xl px-6 py-10">
			<HephaestusLogo className="h-8 w-auto" />
			<section
				aria-labelledby={`${id}-heading`}
				aria-busy={state.status === "loading"}
				className="space-y-4"
			>
				<h1 id={`${id}-heading`} className="text-2xl font-semibold">
					Connect an MCP client
				</h1>
				<AlertRegion>{state.status === "gone" && <Body state={state} />}</AlertRegion>
				{state.status !== "gone" && <Body state={state} />}
			</section>
			{confirmAccess !== undefined && <ConfirmAccessDialog {...confirmAccess} />}
		</PageLayout>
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
	const { refusal } = request;
	const keepFocusOnPage = useFocusOnLeave("main-content");
	const canAllow =
		refusal === undefined &&
		chosenScopes.length > 0 &&
		(passkey === undefined || passkey.status === "confirm");
	return (
		<div className="space-y-4 wrap-anywhere">
			<div>
				<p className="text-lg font-medium">{request.clientHost}</p>
				<p className="text-sm text-muted-foreground">
					Calls itself <span className="font-medium text-foreground">{request.clientName}</span>
				</p>
			</div>
			<p>
				wants to act for you in the workspace{" "}
				<span className="font-medium">{request.workspaceName}</span>.
			</p>
			<FieldSet>
				<FieldLegend>Choose what it may do</FieldLegend>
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
									<FieldLabel>{words?.label ?? scope}</FieldLabel>
									{words !== undefined && <FieldDescription>{words.description}</FieldDescription>}
								</FieldContent>
							</Field>
						);
					})}
				</FieldGroup>
			</FieldSet>
			<div aria-live="polite">
				{chosenScopes.length === 0 && (
					<p className="text-sm">Choose at least one permission, or deny the client.</p>
				)}
			</div>
			<p className="text-sm text-muted-foreground">
				It can never read source code, observations, feedback, conversations or secrets.
			</p>
			<p className="text-sm text-muted-foreground">
				It keeps this access until an admin disconnects it, or until it goes unused for 90 days.
			</p>
			<p className="text-sm text-muted-foreground">
				After you answer, your browser goes to{" "}
				<span className="font-medium">{request.redirectHost}</span>.
			</p>
			{request.loopbackRedirect && (
				<Alert>
					<AlertTitle>The client runs on this computer</AlertTitle>
					<AlertDescription>
						The answer goes to a program on this computer. Allow it only if you started this sign-in
						yourself.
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
