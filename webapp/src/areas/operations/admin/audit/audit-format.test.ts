import { describe, expect, it } from "vitest";

import { EVENT_TYPE_LABELS, eventLabel, eventSeverity } from "./audit-format";

describe("audit events", () => {
	it.each([
		["INTEGRATION_APP_CHANGED", "Integration app settings changed"],
		["EMERGENCY_ACCESS_CHANGED", "Emergency access changed"],
		["ORGANIZATION_CHANGED", "Organization changed"],
		["ORGANIZATION_CREATED", "Organization created"],
		["FIRST_ADMIN_ASSIGNED", "First administrator assigned"],
		["WORKSPACE_REVIEW_PERMISSION", "Reviews setting change refused"],
		["RESEARCH_DATASET_RELEASED", "Research dataset released"],
		["RESEARCH_REMOVAL_RECORDED", "Research removal recorded"],
		["RESEARCH_RESERVED_DAYS_CHANGED", "Reserved research days changed"],
		["INSTANCE_EVENT_REPLAYED", "Instance event replayed"],
		["GITHUB_INSTALLATION_ADOPTED", "GitHub installation adopted"],
		["GITHUB_INSTALLATION_DECLINED", "GitHub installation declined"],
		["ACCOUNT_STATUS_CHANGED", "Account blocked or unblocked"],
	] as const)("names %s in words", (eventType, label) => {
		expect(EVENT_TYPE_LABELS[eventType]).toBe(label);
		expect(eventLabel(eventType)).toBe(label);
	});

	it.each([
		"RESEARCH_DATASET_RELEASED",
		"RESEARCH_REMOVAL_RECORDED",
		"RESEARCH_RESERVED_DAYS_CHANGED",
		"ACCOUNT_STATUS_CHANGED",
		"FIRST_ADMIN_ASSIGNED",
		"INTEGRATION_APP_CHANGED",
		"EMERGENCY_ACCESS_CHANGED",
		"ORGANIZATION_CHANGED",
	])("marks a successful %s as a warning, because it is a high-risk change", (eventType) => {
		expect(eventSeverity(eventType, "SUCCESS")).toBe("warning");
		expect(eventSeverity(eventType, "FAILURE")).toBe("error");
	});

	it.each([
		["INTEGRATION_APP_CHANGED", "Integration app change refused"],
		["EMERGENCY_ACCESS_CHANGED", "Emergency access change refused"],
		["ORGANIZATION_CHANGED", "Organization change refused"],
		["ORGANIZATION_CREATED", "Organization creation refused"],
		["FIRST_ADMIN_ASSIGNED", "First administrator assignment refused"],
	] as const)("distinguishes refused %s requests from completed changes", (eventType, refusal) => {
		expect(eventLabel(eventType, "FAILURE")).toBe(refusal);
		expect(eventLabel(eventType, "SUCCESS")).toBe(EVENT_TYPE_LABELS[eventType]);
	});

	it("keeps a routine event informational", () => {
		expect(eventSeverity("LOGIN", "SUCCESS")).toBe("info");
	});
});
