import { ChevronDownIcon } from "lucide-react";
import {
	ConfirmAccessDialog,
	type ConfirmAccessDialogProps,
} from "@/components/patterns/access/ConfirmAccessDialog";
import { ApprovalPage } from "@/components/patterns/page/ApprovalPage";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
import {
	Collapsible,
	CollapsibleContent,
	CollapsibleSummary,
	CollapsibleTrigger,
} from "@/components/ui/collapsible";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import {
	Field,
	FieldContent,
	FieldDescription,
	FieldLabel,
	FieldLegend,
	FieldSet,
} from "@/components/ui/field";
import { Skeleton } from "@/components/ui/skeleton";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import { isolated } from "@/lib/isolate-text";
import {
	effectiveMcpScopes,
	MCP_PERMISSIONS,
} from "@/modules/accounts/clients/shared/mcp-permissions";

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

const REFUSALS: Record<McpConsentRefusal, { title: string; message: string }> = {
	NOT_ADMIN: {
		title: "Workspace admin access required",
		message: "Ask a workspace admin or owner to connect this client.",
	},
	PASSKEY_RECOVERY_PENDING: {
		title: "Finish passkey recovery",
		message: "Complete recovery in your passkey settings, then start sign-in again in the client.",
	},
};

const INVALID: Record<McpAuthorizationError, string> = {
	INVALID_CLIENT: "The client did not provide a valid client ID.",
	INVALID_CLIENT_METADATA: "We could not verify the client’s details.",
	INVALID_REDIRECT_URI: "The client’s return address is invalid.",
};

/** An admin decides which permissions an MCP client gets in one workspace. */
export function McpConsentPage({ state, confirmAccess }: McpConsentPageProps) {
	const title =
		state.status === "ready" && state.request.refusal === undefined
			? `Allow ${isolated(state.request.clientName)} to access ${isolated(state.request.workspaceName)}?`
			: "Connect an MCP client";
	return (
		<>
			{/* The heading also contains a name that the client supplies. */}
			<div data-agent-hidden>
				<ApprovalPage title={title} loading={state.status === "loading"}>
					<AlertRegion>{state.status === "gone" && <Body state={state} />}</AlertRegion>
					{state.status !== "gone" && <Body state={state} />}
				</ApprovalPage>
			</div>
			{confirmAccess !== undefined && <ConfirmAccessDialog {...confirmAccess} />}
		</>
	);
}

function Body({ state }: Pick<McpConsentPageProps, "state">) {
	const keepFocusOnPage = useFocusOnLeave("main-content");
	switch (state.status) {
		case "loading": {
			return (
				<>
					<span role="status" className="sr-only">
						Loading access request…
					</span>
					<Skeleton className="h-48 w-full" />
				</>
			);
		}
		case "error": {
			return (
				<Alert variant="destructive">
					<AlertTitle>We could not complete this request</AlertTitle>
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
					<AlertTitle>Request no longer available</AlertTitle>
					<AlertDescription>
						This request was already answered or expired after 10 minutes. Start sign-in again in
						the client.
					</AlertDescription>
				</Alert>
			);
		}
		case "invalid": {
			return (
				<Alert variant="destructive">
					<AlertTitle>This client cannot connect</AlertTitle>
					<AlertDescription>{INVALID[state.reason]} Contact the client developer.</AlertDescription>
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
		<div className="space-y-4 wrap-anywhere">
			<Collapsible>
				<div className="flex flex-wrap items-center justify-between gap-x-3 text-sm">
					<p className="text-muted-foreground">
						<bdi className="font-semibold text-foreground">{request.clientHost}</bdi>
						{request.loopbackRedirect ? (
							" · signs in on this computer"
						) : (
							<>
								{" "}
								· returns to <bdi>{request.redirectHost}</bdi>
							</>
						)}
					</p>
					<CollapsibleSummary aria-label="Details about this connection">
						Details
					</CollapsibleSummary>
				</div>
				<CollapsibleContent>
					<DescriptionList variant="compact" className="mt-2">
						<DescriptionListRow label="Name supplied by the client">
							<bdi>{request.clientName}</bdi>
						</DescriptionListRow>
						<DescriptionListRow label="Client host">
							<bdi>{request.clientHost}</bdi>
						</DescriptionListRow>
						<DescriptionListRow label="Redirect host">
							<bdi>{request.redirectHost}</bdi>
						</DescriptionListRow>
					</DescriptionList>
					<div className="mt-2 space-y-2 text-sm text-muted-foreground">
						{currentScopes.length > 0 && (
							<p>
								“Already allowed” means you granted this permission on at least one connection. Your
								other connections keep their permissions.
							</p>
						)}
						<p>
							The client cannot read private conversations, answers hidden from workspace admins or
							secrets.
						</p>
						<p>Admins can disconnect this client in Workspace settings.</p>
					</div>
				</CollapsibleContent>
			</Collapsible>
			{refusal !== undefined && (
				<Alert variant="destructive">
					<AlertTitle>{REFUSALS[refusal].title}</AlertTitle>
					<AlertDescription>
						<bdi>{request.clientName}</bdi> requested access to <bdi>{request.workspaceName}</bdi>.{" "}
						{REFUSALS[refusal].message}
					</AlertDescription>
				</Alert>
			)}
			{refusal === undefined && passkey !== undefined && (
				<PasskeyStep passkey={passkey} pending={pending === "passkey"} />
			)}
			<FieldSet className="gap-1">
				<FieldLegend>Requested permissions</FieldLegend>
				<ul className="divide-y border-y">
					{effectiveMcpScopes(request.scopes).map((scope) => {
						const words = MCP_PERMISSIONS[scope];
						const label = words?.label ?? scope;
						const implicit = !request.scopes.includes(scope);
						// Changing practices includes reading them, so the box cannot say otherwise.
						const included = scope === "practices:read" && chosenScopes.includes("practices:write");
						return (
							<li key={scope} className="py-3">
								<Collapsible>
									<div className="flex items-start gap-2">
										<Field orientation="horizontal">
											<Checkbox
												checked={included || chosenScopes.includes(scope)}
												disabled={
													implicit || included || refusal !== undefined || pending !== undefined
												}
												onCheckedChange={(chosen) => onScopeChange(scope, chosen)}
											/>
											<FieldContent>
												<FieldLabel className="flex-wrap gap-y-1">
													{label}{" "}
													{currentScopes.length > 0 &&
														(currentScopes.includes(scope) ? (
															<span className="text-xs font-normal text-muted-foreground">
																Already allowed
															</span>
														) : (
															<Badge variant="highlight" size="xs">
																New
															</Badge>
														))}
												</FieldLabel>
												{words !== undefined && (
													<FieldDescription>
														{(implicit || included) && "Included with Change practices. "}
														{words.summary}
													</FieldDescription>
												)}
											</FieldContent>
										</Field>
										{words !== undefined && words.details.length > 0 && (
											<CollapsibleTrigger
												render={
													<Button
														variant="ghost"
														size="icon-lg"
														className="group"
														aria-label={`Details for ${label}`}
													/>
												}
											>
												<ChevronDownIcon
													aria-hidden
													className="transition-transform group-aria-expanded:rotate-180 motion-reduce:transition-none"
												/>
											</CollapsibleTrigger>
										)}
									</div>
									{words !== undefined && words.details.length > 0 && (
										<CollapsibleContent>
											<ul className="ms-6 mt-2 list-disc space-y-1.5 ps-4 text-sm">
												{words.details.map((detail) => (
													<li key={detail}>{detail}</li>
												))}
											</ul>
										</CollapsibleContent>
									)}
								</Collapsible>
							</li>
						);
					})}
				</ul>
			</FieldSet>
			<div aria-live="polite" className="empty:hidden">
				{refusal === undefined && chosenScopes.length === 0 && (
					<p className="text-sm">Choose at least one permission or select Deny.</p>
				)}
			</div>
			{refusal === undefined && (
				<div className="space-y-2 text-sm">
					<p className="text-muted-foreground">Access expires after 90 days of inactivity.</p>
					{request.loopbackRedirect && (
						<p>Allow access only if you started this sign-in. Your answer goes to a local app.</p>
					)}
				</div>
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
					{passkey === undefined ? "Allow" : "Allow with passkey"}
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
		<>
			{passkey.status === "add" && (
				<Alert>
					<AlertTitle>Passkey required</AlertTitle>
					<AlertDescription>
						Add a passkey in Settings, then start sign-in again in the client.
					</AlertDescription>
				</Alert>
			)}
			{passkey.status === "unsupported" && (
				<Alert variant="destructive">
					<AlertTitle>This browser cannot use passkeys</AlertTitle>
					<AlertDescription>
						Open this page in a supported browser on a device with your passkey.
					</AlertDescription>
				</Alert>
			)}
			{/* The one announcer of the confirmation: it exists before a message lands in it. */}
			<div aria-live="polite" aria-atomic="true" className="empty:sr-only">
				{pending && <p className="text-sm text-muted-foreground">Waiting for your passkey…</p>}
				{!pending && passkey.status === "confirm" && passkey.error !== undefined && (
					<Alert role="none" variant="destructive">
						<AlertTitle>Passkey verification failed</AlertTitle>
						<AlertDescription>{passkey.error}</AlertDescription>
					</Alert>
				)}
			</div>
		</>
	);
}
