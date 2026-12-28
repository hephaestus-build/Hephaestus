import { describe, expect, it } from "vitest";

import type { ConfigAuditEntryView } from "@/api/types.gen";
import { toFacetOptions } from "@/components/patterns/results/FacetMultiSelect";
import { narrowToEnum } from "@/lib/search-params";

import {
	actionLabel,
	actorDisplay,
	changeSummary,
	ENTITY_TYPE_LABELS,
	entityTypeLabel,
	fieldChanges,
	formatLeaf,
	subjectLabel,
} from "./config-audit-format";

const SNAPSHOT = '{"name":"Primary","enabled":true}';

function entry(over: Partial<ConfigAuditEntryView>): ConfigAuditEntryView {
	return {
		id: 1,
		occurredAt: new Date("2026-07-10T10:00:00Z"),
		actorKind: "USER",
		elevatedViaInstanceAdmin: false,
		action: "UPDATED",
		entityType: "PRACTICE_REVIEW_SETTINGS",
		entityId: "5",
		changedKeys: [],
		...over,
	};
}

describe("label mapping", () => {
	it("maps known types and actions to human labels", () => {
		expect(entityTypeLabel("AGENT_CONFIG")).toBe("AI configuration");
		expect(entityTypeLabel("PRACTICE_DEFINITION")).toBe("Practice");
		expect(actionLabel("CREATED")).toBe("Created");
	});
	it("names the end of team work without assuming a course", () => {
		expect(entityTypeLabel("TEAM_WORK_RETENTION")).toBe("Team work end");
	});
	it("names a removed stopped project by its GitLab ID, because the path is not stored", () => {
		expect(
			subjectLabel(
				entry({ entityType: "STOPPED_PROJECT_WORK", entityId: "7702", action: "DELETED" }),
			).label,
		).toBe("Work of a stopped GitLab project #7702");
	});
	it("names which purse a budget row is about, under either spelling", () => {
		expect(entityTypeLabel("WORKSPACE_INSTANCE_LLM_BUDGET")).toBe("Shared-model AI budget");
		expect(entityTypeLabel("WORKSPACE_LLM_BUDGET")).toBe("Shared-model AI budget");
		expect(entityTypeLabel("WORKSPACE_OWN_PROVIDER_LLM_BUDGET")).toBe("Own-provider AI cap");
		expect(entityTypeLabel("WORKSPACE_BYO_LLM_BUDGET")).toBe("Own-provider AI cap");
	});

	// The audit panels offer, and accept as a filter, exactly the types this map labels.
	it("names a feedback delivery check and accepts it as a Setting filter", () => {
		expect(entityTypeLabel("FEEDBACK_DELIVERY_RECHECK")).toBe("Feedback delivery check");
		const options = toFacetOptions(ENTITY_TYPE_LABELS);
		expect(options).toContainEqual({
			value: "FEEDBACK_DELIVERY_RECHECK",
			label: "Feedback delivery check",
		});
		expect(
			narrowToEnum(
				["FEEDBACK_DELIVERY_RECHECK"],
				options.map((option) => option.value),
			),
		).toStrictEqual(["FEEDBACK_DELIVERY_RECHECK"]);
	});

	it("falls back to the raw value for anything unknown", () => {
		expect(entityTypeLabel("FUTURE_TYPE")).toBe("FUTURE_TYPE");
		expect(entityTypeLabel(undefined)).toBe("Unknown");
		expect(actionLabel(undefined)).toBe("—");
	});
});

describe("fieldChanges", () => {
	it("resolves before/after leaves for each changed key", () => {
		const changes = fieldChanges(
			entry({
				changedKeys: ["cooldownMinutes"],
				oldValue: '{"cooldownMinutes":30,"skipDrafts":true}',
				newValue: '{"cooldownMinutes":10,"skipDrafts":true}',
			}),
		);
		expect(changes).toStrictEqual([{ path: "cooldownMinutes", before: "30", after: "10" }]);
	});

	it("renders a cleared override as 'not set', not an absent field", () => {
		const [change] = fieldChanges(
			entry({
				changedKeys: ["cooldownMinutes"],
				oldValue: '{"cooldownMinutes":30}',
				newValue: '{"cooldownMinutes":null}',
			}),
		);
		expect(change).toStrictEqual({ path: "cooldownMinutes", before: "30", after: "not set" });
	});

	it("resolves nested dot-paths to the leaf, not the container", () => {
		const [change] = fieldChanges(
			entry({
				changedKeys: ["volumeCaps.perPullRequest"],
				oldValue: '{"volumeCaps":{"perPullRequest":5}}',
				newValue: '{"volumeCaps":{"perPullRequest":3}}',
			}),
		);
		expect(change).toStrictEqual({ path: "volumeCaps.perPullRequest", before: "5", after: "3" });
	});

	it("masks a credential boolean end-to-end through fieldChanges, not just in formatLeaf isolation", () => {
		expect(
			fieldChanges(
				entry({
					entityType: "AGENT_CONFIG",
					changedKeys: ["llmApiKeySet"],
					oldValue: '{"llmApiKeySet":false}',
					newValue: '{"llmApiKeySet":true}',
				}),
			),
		).toStrictEqual([{ path: "llmApiKeySet", before: "not set", after: "••••••" }]);
		expect(
			fieldChanges(
				entry({
					changedKeys: ["publicKey"],
					oldValue: '{"publicKey":false}',
					newValue: '{"publicKey":true}',
				}),
			),
		).toStrictEqual([{ path: "publicKey", before: "false", after: "true" }]);
	});

	it.each<
		["CREATED" | "DELETED", "before" | "after", Pick<ConfigAuditEntryView, "oldValue" | "newValue">]
	>([
		["CREATED", "before", { newValue: SNAPSHOT }],
		["DELETED", "after", { oldValue: SNAPSHOT }],
	])("gives a %s row no %s side", (action, absentSide, snapshot) => {
		const changes = fieldChanges(entry({ action, changedKeys: ["name", "enabled"], ...snapshot }));
		expect(changes.every((change) => change[absentSide] === null)).toBe(true);
		expect(changes.map((change) => change.path).sort()).toStrictEqual(["enabled", "name"]);
	});
});

describe("formatLeaf", () => {
	it("masks a credential-shaped boolean so it is never mistaken for the secret", () => {
		expect(formatLeaf(true, "llmApiKeySet")).toBe("••••••");
		expect(formatLeaf(false, "llmApiKeySet")).toBe("not set");
	});
	it.each<[unknown, string | undefined, string]>([
		[true, "enabled", "true"],
		[42, "timeoutSeconds", "42"],
		["gpt-5", "modelName", "gpt-5"],
		[null, undefined, "not set"],
		[undefined, undefined, "not set"],
	])("renders %s as %s", (value, key, expected) => {
		expect(formatLeaf(value, key)).toBe(expected);
	});
});

describe("changeSummary", () => {
	it("names the removal of per-person results for admins", () => {
		expect(
			changeSummary(
				entry({
					entityType: "WORKSPACE_VISIBILITY",
					action: "DELETED",
					changedKeys: ["perPersonResultsForAdmins"],
					oldValue: '{"perPersonResultsForAdmins":true}',
				}),
			),
		).toBe("Names in admin practice results removed");
	});

	it("leaves the summary empty for created/deleted, where the Action badge already says it", () => {
		expect(changeSummary(entry({ action: "CREATED", newValue: "{}" }))).toBe("");
		expect(changeSummary(entry({ action: "DELETED", oldValue: "{}" }))).toBe("");
	});
	it("labels nested fields and keeps the units of limits", () => {
		expect(
			changeSummary(
				entry({
					changedKeys: ["cooldownMinutes", "volumeCaps.perPullRequest"],
					oldValue: '{"cooldownMinutes":30,"volumeCaps":{"perPullRequest":5}}',
					newValue: '{"cooldownMinutes":10,"volumeCaps":{"perPullRequest":3}}',
				}),
			),
		).toBe("Cooldown (minutes): 30 → 10 · Volume caps / Per pull request: 5 → 3");
	});

	it.each(["monthlyLlmBudgetUsd", "monthlyBudgetUsd"])("names the monthly limit for %s", (path) => {
		const change = entry({
			changedKeys: [path],
			oldValue: JSON.stringify({ [path]: null, choice: "NO_LIMIT" }),
			newValue: JSON.stringify({ [path]: 12.5, choice: "LIMIT" }),
		});
		expect(changeSummary(change)).toBe("Monthly limit: No limit → $12.50");
		expect(changeSummary({ ...change, oldValue: "{}" })).toBe("Monthly limit: not set → $12.50");
		expect(
			changeSummary({
				...change,
				oldValue: JSON.stringify({ [path]: null, choice: "NO_LIMIT_NOT_CHOSEN_BY_PERSON" }),
			}),
		).toBe("Monthly limit: No limit (not chosen by a person) → $12.50");
		expect(
			changeSummary({
				...change,
				oldValue: JSON.stringify({ [path]: 0, choice: "LIMIT" }),
			}),
		).toBe("Monthly limit: $0 → $12.50");
	});
	it("collapses many field changes to a count, leaving the field names to the detail sheet", () => {
		expect(
			changeSummary(
				entry({
					changedKeys: ["a", "b", "c"],
					oldValue: '{"a":1,"b":1,"c":1}',
					newValue: '{"a":2,"b":2,"c":2}',
				}),
			),
		).toBe("3 fields changed");
	});
});

describe("subjectLabel", () => {
	it("enriches the subject with a name from the snapshot when present", () => {
		expect(
			subjectLabel(
				entry({
					entityType: "AGENT_CONFIG",
					entityId: "42",
					newValue: '{"name":"GPT-5 reviewer"}',
				}),
			),
		).toStrictEqual({ label: "AI configuration “GPT-5 reviewer”", hint: "AI configuration #42" });
	});
	it("falls back to type + identifier without inventing a name", () => {
		expect(
			subjectLabel(entry({ entityType: "AGENT_CONFIG", entityId: "42", newValue: "{}" })),
		).toStrictEqual({
			label: "AI configuration #42",
		});
	});
	it("renders a slug identifier as-is", () => {
		expect(
			subjectLabel(
				entry({ entityType: "MODEL_ASSIGNMENT", entityId: "practice-config", newValue: "{}" }),
			),
		).toStrictEqual({ label: "Model assignment practice-config" });
	});
});

describe("actorDisplay", () => {
	it("shows a signed-in user by name", () => {
		expect(
			actorDisplay(
				entry({ actorKind: "USER", actorAccountId: 7, actor: { id: 7, displayName: "Grace" } }),
			),
		).toStrictEqual({ kind: "USER", primary: "Grace", primaryEmail: undefined, filterId: 7 });
	});
	it("labels a background actor 'System'", () => {
		expect(actorDisplay(entry({ actorKind: "SYSTEM", actor: undefined }))).toStrictEqual({
			kind: "SYSTEM",
			primary: "System",
		});
	});
	it("attributes impersonation to the operator, showing the assumed identity", () => {
		expect(
			actorDisplay(
				entry({
					actorKind: "IMPERSONATED",
					actorAccountId: 42,
					actor: { id: 42, displayName: "Ada" },
					actingAccountId: 7,
					actingActor: { id: 7, displayName: "Grace" },
				}),
			),
		).toStrictEqual({
			kind: "IMPERSONATED",
			primary: "Grace",
			primaryEmail: undefined,
			actingAs: "Ada",
			filterId: 7,
		});
	});
});

describe("degrading on unusable data", () => {
	it("treats an unparseable snapshot as absent rather than blanking the row", () => {
		const broken = entry({ action: "UPDATED", oldValue: "{not json", newValue: "{also not json" });
		expect(fieldChanges(broken)).toStrictEqual([]);
		expect(changeSummary(broken)).toBe("");
	});
});
