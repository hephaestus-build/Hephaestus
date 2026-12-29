import type { ConfigAuditEntryView } from "@/api/types.gen";
import { refLabel } from "@/areas/operations/admin/audit/ref-label";
import { humanizeToken } from "@/lib/humanize";
import { isRecord } from "@/lib/is-record";
import { formatCapUsd } from "@/lib/money";
import { hasText } from "@/lib/text";

type EntityType = NonNullable<ConfigAuditEntryView["entityType"]>;
export type Action = NonNullable<ConfigAuditEntryView["action"]>;
type ActorKind = NonNullable<ConfigAuditEntryView["actorKind"]>;

/** The trail is append-only, so a row keeps the spelling it was written under: entity types that no
 * longer exist under these names must still read as the thing they describe. */
const RENAMED_ENTITY_TYPE_LABELS = {
	AGENT_BINDING: "Model assignment",
	AGENT_CONFIG: "AI configuration",
	AI_CONFIG_BINDING: "Model assignment",
	PRACTICE_ACTIVE: "Practice review participation",
	WORKSPACE_LLM_BUDGET: "Shared-model AI budget",
	WORKSPACE_BYO_LLM_BUDGET: "Own-provider AI cap",
} satisfies Partial<Record<EntityType, string>>;

export const ENTITY_TYPE_LABELS: Record<EntityType, string> = {
	PROVIDER_RESOURCE_RELEASE: "Provider resource cleanup release",
	PRACTICE_REVIEW_SETTINGS: "Review settings",
	MODEL_ASSIGNMENT: "Model assignment",
	WORKSPACE_ROLE: "Workspace role",
	ACTIVITY_AUTOMATION: "Activity automation",
	WORKSPACE_FEATURES: "Feature flags",
	MENTORING_PLAN: "Mentoring plan",
	TEAM_PROJECT: "Team project",
	TEAM_WORK_RETENTION: "Team work end",
	TEAM_PROJECT_WORK_END: "Team project work end",
	WORKSPACE_SUPPORT_RESOURCES: "Support resources",
	PROJECT_SELECTION: "Followed GitLab projects",
	STOPPED_PROJECT_WORK: "Work of a stopped GitLab project",
	WORKSPACE_STATUS: "Workspace status",
	WORKSPACE_TOKEN: "Access token",
	WORKSPACE_VISIBILITY: "Visibility",
	PRACTICE_USAGE: "Practice review participation",
	PRACTICE_DEFINITION: "Practice",
	PRACTICE_GROUP: "Practice group",
	PRACTICE_REPOSITORY: "Practice repository",
	CATALOG_PRACTICE: "Catalog practice",
	CATALOG_GROUP: "Catalog group",
	WORKSPACE_INSTANCE_LLM_BUDGET: "Shared-model AI budget",
	WORKSPACE_OWN_PROVIDER_LLM_BUDGET: "Own-provider AI cap",
	REVIEW_BATCH: "Review of past work",
	REVIEW_SCHEDULE: "Recurring check for new work",
	WORKSPACE_LLM_CONNECTION: "Workspace AI provider",
	WORKSPACE_LLM_MODEL: "Workspace model",
	FEEDBACK_DELIVERY_RECHECK: "Feedback delivery check",
	...RENAMED_ENTITY_TYPE_LABELS,
};

export const ACTION_LABELS: Record<Action, string> = {
	CREATED: "Created",
	UPDATED: "Updated",
	DELETED: "Deleted",
};

export const ACTION_BADGE: Record<Action, "default" | "secondary" | "outline"> = {
	CREATED: "default",
	UPDATED: "secondary",
	DELETED: "outline",
};

/** Widened: an append-only row can carry a spelling this build has no label for. */
const ENTITY_TYPE_LOOKUP: Record<string, string | undefined> = ENTITY_TYPE_LABELS;
const ACTION_LOOKUP: Record<string, string | undefined> = ACTION_LABELS;

export function entityTypeLabel(entityType: string | undefined): string {
	if (!hasText(entityType)) {
		return "Unknown";
	}
	return ENTITY_TYPE_LOOKUP[entityType] ?? entityType;
}

export function actionLabel(action: string | undefined): string {
	if (!hasText(action)) {
		return "—";
	}
	return ACTION_LOOKUP[action] ?? action;
}

export interface ActorDisplay {
	kind: ActorKind;
	primary: string;
	primaryEmail?: string;
	actingAs?: string;
	filterId?: number;
}

/**
 * Who caused the change. On an impersonated row `actingActor` is the operator and `actor` the identity
 * they assumed: swapping them attributes the operator's changes to their victim.
 */
export function actorDisplay(entry: ConfigAuditEntryView): ActorDisplay {
	const kind = entry.actorKind ?? "SYSTEM";
	if (kind === "SYSTEM") {
		return { kind, primary: "System" };
	}
	if (kind === "IMPERSONATED") {
		return {
			kind,
			primary: refLabel(entry.actingActor, entry.actingAccountId) ?? "Unknown",
			primaryEmail: entry.actingActor?.email,
			actingAs: refLabel(entry.actor, entry.actorAccountId) ?? undefined,
			filterId: entry.actingAccountId,
		};
	}
	return {
		kind,
		primary: refLabel(entry.actor, entry.actorAccountId) ?? "Unknown",
		primaryEmail: entry.actor?.email,
		filterId: entry.actorAccountId,
	};
}

export interface FieldChange {
	/** Dot-path, e.g. `volumeCaps.perPullRequest`. */
	path: string;
	before: string | null;
	after: string | null;
}

// Shared models and a workspace's own provider use different keys for a monthly limit.
const MONTHLY_LIMITS = new Set(["monthlyLlmBudgetUsd", "monthlyBudgetUsd"]);
const FIELD_LABELS = new Map([
	["choice", "Limit choice"],
	["cooldownMinutes", "Cooldown (minutes)"],
	["timeoutSeconds", "Timeout (seconds)"],
	["llmApiKeySet", "API key"],
	["tokenSet", "Access token"],
	["baseUrl", "Base URL"],
	["apiProtocol", "API protocol"],
	["modelName", "Model"],
	["instanceModelId", "Shared model ID"],
	["workspaceModelId", "Workspace model ID"],
	["upstreamModelId", "Provider model ID"],
	["gitlabProjectId", "GitLab project ID"],
	["budgetUsd", "Budget (USD)"],
	["estimatedCostUsd", "Estimated cost (USD)"],
	["per1mInputUsd", "Input (USD per million tokens)"],
	["per1mOutputUsd", "Output (USD per million tokens)"],
	["per1mCacheReadUsd", "Cache read (USD per million tokens)"],
	["per1mCacheWriteUsd", "Cache write (USD per million tokens)"],
	["perPersonResultsForAdmins", "Names in admin practice results"],
]);

export function fieldLabel(path: string): string {
	if (MONTHLY_LIMITS.has(path)) {
		return "Monthly limit";
	}
	return path
		.split(".")
		.map((key) => FIELD_LABELS.get(key) ?? humanizeToken(key))
		.join(" / ");
}

/**
 * A leaf value as display text. The server redacts credentials to a `…Set` boolean, which renders
 * masked so the boolean is never read as the secret; the suffix anchor keeps `publicKey` out of it.
 */
export function formatLeaf(value: unknown, path?: string): string {
	if (value === undefined || value === null) {
		return "not set";
	}
	if (
		typeof value === "boolean" &&
		hasText(path) &&
		/(?:key|secret|token|password)set$/iu.test(path)
	) {
		return value ? "••••••" : "not set";
	}
	if (typeof value === "boolean" || typeof value === "number") {
		return String(value);
	}
	if (typeof value === "string") {
		return value.length === 0 ? '""' : value;
	}
	return JSON.stringify(value);
}

export function fieldChanges(entry: ConfigAuditEntryView): FieldChange[] {
	const before = parseSnapshot(entry.oldValue);
	const after = parseSnapshot(entry.newValue);
	return (entry.changedKeys ?? []).map((path) => ({
		path,
		before: before ? fieldValue(before, path) : null,
		after: after ? fieldValue(after, path) : null,
	}));
}

function fieldValue(snapshot: Record<string, unknown>, path: string): string {
	const value = leafAt(snapshot, path);
	if (MONTHLY_LIMITS.has(path)) {
		if (typeof value === "number") {
			return formatCapUsd(value);
		}
		if (
			value === null &&
			(snapshot.choice === "NO_LIMIT" || snapshot.choice === "NO_LIMIT_NOT_CHOSEN_BY_PERSON")
		) {
			return limitChoiceLabel(snapshot.choice);
		}
	}
	if (path === "choice" && typeof value === "string") {
		return limitChoiceLabel(value);
	}
	return formatLeaf(value, path);
}

function limitChoiceLabel(choice: string): string {
	return choice === "NO_LIMIT_NOT_CHOSEN_BY_PERSON"
		? "No limit (not chosen by a person)"
		: humanizeToken(choice);
}

export function subjectLabel(entry: ConfigAuditEntryView): { label: string; hint?: string } {
	const type = entityTypeLabel(entry.entityType);
	const snapshot = parseSnapshot(entry.newValue) ?? parseSnapshot(entry.oldValue);
	const name =
		snapshot && typeof snapshot.name === "string" && snapshot.name ? snapshot.name : undefined;
	const id = entry.entityId;
	if (hasText(name)) {
		return {
			label: `${type} “${name}”`,
			hint: hasText(id) ? `${type} ${identifier(id)}` : undefined,
		};
	}
	return { label: hasText(id) ? `${type} ${identifier(id)}` : type };
}

/**
 * The one row that the removal of Per-person results for admins wrote for each workspace that had them
 * on (ADR 0125). Its old value is the setting, and nothing replaces it.
 */
function isPerPersonResultsRemoval(entry: ConfigAuditEntryView): boolean {
	return (
		entry.entityType === "WORKSPACE_VISIBILITY" &&
		entry.action === "DELETED" &&
		(entry.changedKeys ?? []).includes("perPersonResultsForAdmins")
	);
}

export function changeSummary(entry: ConfigAuditEntryView): string {
	if (isPerPersonResultsRemoval(entry)) {
		return "Names in admin practice results removed";
	}
	if (entry.action === "CREATED" || entry.action === "DELETED") {
		return "";
	}
	const changes = fieldChanges(entry);
	if (changes.length === 0) {
		return "";
	}
	if (changes.length <= 2) {
		return changes
			.map((c) => `${fieldLabel(c.path)}: ${c.before ?? "—"} → ${c.after ?? "—"}`)
			.join(" · ");
	}
	return `${changes.length} fields changed`;
}

function identifier(entityId: string): string {
	return /^\d+$/u.test(entityId) ? `#${entityId}` : entityId;
}

function parseSnapshot(value: string | undefined): Record<string, unknown> | null {
	if (!hasText(value)) {
		return null;
	}
	try {
		const parsed: unknown = JSON.parse(value);
		return isRecord(parsed) ? parsed : null;
	} catch {
		return null;
	}
}

function leafAt(obj: Record<string, unknown>, path: string): unknown {
	let leaf: unknown = obj;
	for (const segment of path.split(".")) {
		leaf = isRecord(leaf) ? leaf[segment] : undefined;
	}
	return leaf;
}
