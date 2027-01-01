import { describe, expect, it } from "vitest";

import { EVENT_TYPE_LABELS, eventLabel, eventSeverity } from "./audit-format";

describe("audit events", () => {
	it.each([
		["ORGANIZATION_CREATED", "Organization created"],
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
	])("marks a successful %s as a warning, because it is a high-risk change", (eventType) => {
		expect(eventSeverity(eventType, "SUCCESS")).toBe("warning");
		expect(eventSeverity(eventType, "FAILURE")).toBe("error");
	});

	it("distinguishes refused requests from completed organization changes", () => {
		expect(eventLabel("ORGANIZATION_CREATED", "FAILURE")).toBe("Organization creation refused");
		expect(eventLabel("FIRST_ADMIN_ASSIGNED", "FAILURE")).toBe(
			"First administrator assignment refused",
		);
		expect(eventLabel("FIRST_ADMIN_ASSIGNED", "SUCCESS")).toBe("First administrator assigned");
		expect(eventSeverity("FIRST_ADMIN_ASSIGNED", "SUCCESS")).toBe("warning");
	});

	it("keeps a routine event informational", () => {
		expect(eventSeverity("LOGIN", "SUCCESS")).toBe("info");
	});
});
