import type { AdminListAuthEventsData } from "@/api/types.gen";
import { humanizeToken } from "@/lib/humanize";
import { hasText } from "@/lib/text";

export type AuditSeverity = "error" | "warning" | "info";

const HIGH_RISK_EVENTS = new Set([
	"FIRST_ADMIN_ASSIGNED",
	"ORGANIZATION_ROLE_CHANGED",
	"IMPERSONATION_BEGIN",
	"WORKSPACE_ELEVATION",
	"APP_ROLE_CHANGED",
	"INTEGRATION_APP_CHANGED",
	"EMERGENCY_ACCESS_CHANGED",
	"ORGANIZATION_CHANGED",
	"ACCOUNT_STATUS_CHANGED",
	"ACCOUNT_DELETED",
	"JWT_REVOKED",
	"IDENTITY_UNLINKED",
	// Pseudonymous personal data left the instance, or an admin attested its removal downstream.
	"RESEARCH_DATASET_RELEASED",
	"RESEARCH_REMOVAL_RECORDED",
	// Days can become available for an export again, or an admin reserved more of them.
	"RESEARCH_RESERVED_DAYS_CHANGED",
]);

export function eventSeverity(eventType: string, result: string): AuditSeverity {
	if (result === "FAILURE") {
		return "error";
	}
	if (HIGH_RISK_EVENTS.has(eventType)) {
		return "warning";
	}
	return "info";
}

export type AuthEventType = NonNullable<
	NonNullable<AdminListAuthEventsData["query"]>["eventType"]
>[number];

const labels = {
	EMERGENCY_ACCESS_CHANGED: "Emergency access changed",
	ORGANIZATION_CHANGED: "Organization changed",
	ORGANIZATION_CREATED: "Organization created",
	FIRST_ADMIN_ASSIGNED: "First administrator assigned",
	WORKSPACE_REVIEW_PERMISSION: "Reviews setting change refused",
	INTEGRATION_APP_CHANGED: "Integration app settings changed",
	ORGANIZATION_ROLE_CHANGED: "Organization role changed",
	PASSKEY_CHANGED: "Passkey changes",
	PASSKEY_VERIFIED: "Passkey verification",
	LOGIN: "Sign-in",
	LOGIN_FAILED: "Failed sign-in",
	LOGOUT: "Sign-out",
	TOKEN_REFRESH: "Token refresh",
	JWT_REVOKED: "Sessions revoked",
	IDENTITY_LINKED: "Sign-in account connected",
	IDENTITY_UNLINKED: "Sign-in account disconnected",
	IMPERSONATION_BEGIN: "Impersonation started",
	IMPERSONATION_END: "Impersonation ended",
	ACCOUNT_DELETED: "Account deleted",
	EXPORT_REQUESTED: "Data export requested",
	APP_ROLE_CHANGED: "Instance role changed",
	ACCOUNT_STATUS_CHANGED: "Account blocked or unblocked",
	RESEARCH_CONSENT_REVOKED: "Research consent revoked",
	RESEARCH_DATASET_RELEASED: "Research dataset released",
	RESEARCH_REMOVAL_RECORDED: "Research removal recorded",
	RESEARCH_RESERVED_DAYS_CHANGED: "Reserved research days changed",
	WORKSPACE_ELEVATION: "Workspace reached as instance admin",
	WORKSPACE_OWNER_CHANGE: "Workspace owner change",
	WORKSPACE_DELETION: "Workspace deletion",
	PROVIDER_RESOURCE_RELEASE: "Provider resource cleanup release",
	WORKSPACE_LLM_CONNECTION_CHANGE: "Workspace AI provider change",
	WORKSPACE_TOKEN_REPLACEMENT: "Workspace token replacement",
	WORKSPACE_TOKEN_CONNECTION: "Connect with a token",
	WORKSPACE_CREATION_WITH_TOKEN: "Create a workspace",
	INSTANCE_EVENT_REPLAYED: "Instance event replayed",
	GITHUB_INSTALLATION_ADOPTED: "GitHub installation adopted",
	GITHUB_INSTALLATION_DECLINED: "GitHub installation declined",
	LLM_CONNECTION_CREATED: "Connection added",
	LLM_CONNECTION_UPDATED: "Connection updated",
	LLM_CONNECTION_DELETED: "Connection deleted",
	LLM_MODEL_CREATED: "Model added",
	LLM_MODEL_UPDATED: "Model updated",
	LLM_MODEL_DELETED: "Model deleted",
	LLM_MODEL_PRICE_CHANGED: "Model price changed",
	LLM_MODEL_SHARING_CHANGED: "Model sharing changed",
	LLM_SETTINGS_CHANGED: "AI settings changed",
	LOGIN_PROVIDER_CREATED: "Sign-in provider added",
	LOGIN_PROVIDER_UPDATED: "Sign-in provider updated",
	LOGIN_PROVIDER_DELETED: "Sign-in provider deleted",
	SILENT_MODE_CHANGED: "Silent mode changed",
	EMERGENCY_STOP_CHANGED: "Emergency stop changed",
	RESTORE_CHECKS_STOPPED: "Restore checks stopped",
	RESTORE_HOLD_RAISED: "Sends held again",
	PUBLIC_ADDRESS_CONFIRMED: "New public address confirmed",
	PROVIDER_CHANGES_HELD: "Provider changes held",
	OPERATOR_STATEMENT_CHANGED: "Operator statement changed",
	PUBLIC_USAGE_CHANGED: "Statistics page turned on or off",
	PRODUCT_FEEDBACK_DESTINATIONS_CHANGED: "Product feedback destinations changed",
	PRODUCT_FEEDBACK_CLEANUP_CONFIRMED: "Product feedback cleanup step confirmed",
	PRODUCT_FEEDBACK_FILED_BY_ADMIN: "Saved product feedback sent into filing",
	MCP_CLIENT_APPROVED: "MCP client allowed",
	MCP_CLIENT_REFUSED: "MCP client denied",
	MCP_CLIENT_REVOKED: "MCP client disconnected",
	PERSON_DATA_PREVIEWED: "Person data previewed",
	PERSON_DATA_EXPORTED: "Person data exported",
	PERSON_DATA_ERASURE_REQUESTED: "Person data erasure requested",
	PERSON_DATA_NAMESPACE_REMEDIED: "Login removed from a purged personal workspace",
};

export const EVENT_TYPE_LABELS: Record<AuthEventType, string> = labels;

const refusals = new Map([
	["ORGANIZATION_CREATED", "Organization creation refused"],
	["FIRST_ADMIN_ASSIGNED", "First administrator assignment refused"],
	["ORGANIZATION_CHANGED", "Organization change refused"],
	["EMERGENCY_ACCESS_CHANGED", "Emergency access change refused"],
	["INTEGRATION_APP_CHANGED", "Integration app change refused"],
]);

export function eventLabel(eventType: string, result?: string): string {
	if (result === "FAILURE") {
		const refusal = refusals.get(eventType);
		if (refusal !== undefined) {
			return refusal;
		}
	}
	const known = (EVENT_TYPE_LABELS as Record<string, string | undefined>)[eventType];
	if (hasText(known)) {
		return known;
	}
	return humanizeToken(eventType);
}

export function resultLabel(result: string): string {
	return result === "FAILURE" ? "Failure" : "Success";
}

const SEVERITY_DOT: Record<AuditSeverity, string> = {
	error: "bg-destructive",
	warning: "bg-warning",
	info: "bg-muted-foreground/40",
};

/** Import this rather than re-deriving the colours; a second copy drifts silently. */
export function severityDotClass(severity: AuditSeverity): string {
	return SEVERITY_DOT[severity];
}

/** The dot's hue is the only visual marker of a high-risk event, so screen readers hear it. */
export function severityScreenReaderPrefix(severity: AuditSeverity): string | null {
	return severity === "warning" ? "High-risk event: " : null;
}
