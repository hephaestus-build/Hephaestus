import type { AdminListAuthEventsData } from "@tumaet/hephaestus-sdk/generated/types.gen";
import { humanizeToken } from "@/lib/humanize";
import { isRecord } from "@/lib/is-record";
import { hasText } from "@/lib/text";

export type AuditSeverity = "error" | "warning" | "info";

const HIGH_RISK_EVENTS = new Set([
	"USER_VIEW",
	"IMPERSONATION_BEGIN",
	"WORKSPACE_ELEVATION",
	"APP_ROLE_CHANGED",
	"ACCOUNT_STATUS_CHANGED",
	"ACCOUNT_DELETED",
	"JWT_REVOKED",
	"IDENTITY_UNLINKED",
	// Pseudonymous personal data left the instance, or an admin attested its removal downstream.
	"RESEARCH_DATASET_RELEASED",
	"RESEARCH_REMOVAL_RECORDED",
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

export const EVENT_TYPE_LABELS: Record<AuthEventType, string> = {
	// Only rows from before the user view was removed carry it.
	USER_VIEW: "User view (removed)",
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
	WORKSPACE_ELEVATION: "Workspace reached as instance admin",
	WORKSPACE_OWNER_CHANGE: "Workspace owner change",
	WORKSPACE_DELETION: "Workspace deletion",
	PROVIDER_RESOURCE_RELEASE: "Provider removal release",
	PRACTICE_REPOSITORY_CHANGE: "Practice repository change",
	INSTALLATION_EVENT_REPLAYED: "Installation event replayed",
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
	LOGIN_PROVIDER_CREATED: "Login provider added",
	LOGIN_PROVIDER_UPDATED: "Login provider updated",
	LOGIN_PROVIDER_DELETED: "Login provider deleted",
	SILENT_MODE_CHANGED: "Silent mode changed",
	OPERATOR_STATEMENT_CHANGED: "Operator statement changed",
	PUBLIC_ACTIVITY_CHANGED: "Public activity publication changed",
	PUBLIC_USAGE_CHANGED: "Hephaestus in numbers turned on or off",
	PUBLIC_USAGE_WITHDRAWN: "Figures withdrawn from Hephaestus in numbers",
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

export function eventLabel(eventType: string): string {
	const known = (EVENT_TYPE_LABELS as Record<string, string | undefined>)[eventType];
	if (hasText(known)) {
		return known;
	}
	return humanizeToken(eventType);
}

export function resultLabel(result: string): string {
	return result === "FAILURE" ? "Failure" : "Success";
}

export function humanizeDetails(details: string | undefined): string | null {
	if (!hasText(details)) {
		return null;
	}
	let parsed: unknown;
	try {
		parsed = JSON.parse(details);
	} catch {
		return details;
	}
	if (!isRecord(parsed)) {
		return String(parsed);
	}
	if ("from" in parsed || "to" in parsed) {
		return `${stringify(parsed.from)} → ${stringify(parsed.to)}`;
	}
	const entries = Object.entries(parsed);
	if (entries.length === 0) {
		return null;
	}
	return entries.map(([k, v]) => `${k}: ${stringify(v)}`).join(", ");
}

function stringify(value: unknown): string {
	if (value === null || value === undefined) {
		return "—";
	}
	if (typeof value === "string") {
		return value;
	}
	if (typeof value === "number" || typeof value === "boolean") {
		return String(value);
	}
	// Objects and arrays: `String` would give "[object Object]" or a bare comma-joined run.
	return JSON.stringify(value);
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
