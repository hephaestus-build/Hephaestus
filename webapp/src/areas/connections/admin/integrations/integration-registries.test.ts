import { describe, expect, it } from "vitest";

import {
	ConnectionProblemActionSchema,
	ConnectionProblemTypeSchema,
	IntegrationKindSchema,
	SyncJobStatusSchema,
	SyncJobTriggerSchema,
	SyncJobTypeSchema,
} from "@/api/schemas.gen";
import {
	connectionProblemCopy,
	PROBLEM_COPY,
	REMOVAL_COPY,
	TOOL_WORDS,
} from "./connection-problem-copy";
import { JOB_STATUS_DEFS, JOB_TRIGGER_LABEL, JOB_TYPE_LABEL } from "./sync-format";
import { DETAIL_ROUTE, KIND_ICON } from "./WorkspaceIntegrationOverviewCard";

describe("integration registries", () => {
	it("does not offer a settings page for submitted Figma work", () => {
		expect(DETAIL_ROUTE.FIGMA).toBeUndefined();
	});

	it.each([
		["sync job status", Object.keys(JOB_STATUS_DEFS), SyncJobStatusSchema],
		["sync job trigger", Object.keys(JOB_TRIGGER_LABEL), SyncJobTriggerSchema],
		["sync job type", Object.keys(JOB_TYPE_LABEL), SyncJobTypeSchema],
		["integration detail route", Object.keys(DETAIL_ROUTE), IntegrationKindSchema],
		["connection problem", Object.keys(PROBLEM_COPY), ConnectionProblemTypeSchema],
		["connection removal", Object.keys(REMOVAL_COPY), ConnectionProblemActionSchema],
		["integration words", Object.keys(TOOL_WORDS), IntegrationKindSchema],
		["integration icon", Object.keys(KIND_ICON), IntegrationKindSchema],
	] as const)("the %s registry covers the API examples", (_name, keys, schema) => {
		expect([...keys].sort()).toStrictEqual([...schema.examples].sort());
	});

	it("has sentences for a problem, action and integration that a newer server names", () => {
		const copy = connectionProblemCopy(
			{ type: "CREDENTIAL_LOST", action: "CALL_SUPPORT" },
			"JIRA",
			"Jira",
		);
		expect(copy.title).toBe("Jira needs attention");
		expect(copy.happened).toMatch(/Reload the page/u);
		expect(copy.removal).toBe("Ask your instance operator to fix it.");
	});
});
