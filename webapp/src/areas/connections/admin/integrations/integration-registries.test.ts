import { describe, expect, it } from "vitest";

import {
	ConnectionProblemActionSchema,
	ConnectionProblemTypeSchema,
	IntegrationKindSchema,
	SyncJobStatusSchema,
	SyncJobTriggerSchema,
	SyncJobTypeSchema,
} from "@/api/schemas.gen";
import { PROVIDER_ICONS } from "@/components/icons/integration-provider-icons";
import { DETAIL_ROUTE } from "@/lib/provider/integration-routes";
import {
	connectionProblemCopy,
	PROBLEM_COPY,
	REPAIR_COPY,
	TOOL_WORDS,
} from "./connection-problem-copy";
import { JOB_STATUS_DEFS, JOB_TRIGGER_LABEL, JOB_TYPE_LABEL } from "./sync-format";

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
		["connection repair", Object.keys(REPAIR_COPY), ConnectionProblemActionSchema],
		["integration words", Object.keys(TOOL_WORDS), IntegrationKindSchema],
		["integration icon", Object.keys(PROVIDER_ICONS), IntegrationKindSchema],
	] as const)("the %s registry covers the API examples", (_name, keys, schema) => {
		expect([...keys].sort()).toStrictEqual([...schema.examples].sort());
	});

	it.each([
		[
			["acme/api"],
			"Hephaestus could not confirm the webhook of 1 project: acme/api.",
			"on this project, or stop monitoring it.",
		],
		[
			["acme/api", "acme/web"],
			"Hephaestus could not confirm the webhooks of 2 projects: acme/api and acme/web.",
			"on these projects, or stop monitoring them.",
		],
		// The admin stopped monitoring the only project, and the next check has not run yet.
		[
			[],
			"Hephaestus could not confirm the webhooks of some projects.",
			"on these projects, or stop monitoring them.",
		],
	])("says which projects have no webhook: %j", (projects, happened, repair) => {
		const copy = connectionProblemCopy(
			{ type: "WEBHOOK_UNAVAILABLE", action: "GRANT_WEBHOOK_ACCESS", projects },
			"GITLAB",
			"GitLab",
		);
		expect(copy.happened).toContain(happened);
		expect(copy.repair).toContain(repair);
	});

	it("tells an Outline admin nothing about the roles of GitLab", () => {
		const copy = connectionProblemCopy(
			{ type: "WEBHOOK_UNAVAILABLE", action: "GRANT_WEBHOOK_ACCESS" },
			"OUTLINE",
			"Outline",
		);
		expect(copy.happened).toContain("its webhook in Outline");
		expect(copy.repair).toContain("the API key can manage webhooks in Outline");
	});

	it("has sentences for a problem, action and integration that a newer server names", () => {
		const copy = connectionProblemCopy(
			{ type: "CREDENTIAL_LOST", action: "CALL_SUPPORT" },
			"JIRA",
			"Jira",
		);
		expect(copy.title).toBe("Jira needs attention");
		expect(copy.happened).toMatch(/Reload the page/u);
		expect(copy.repair).toBe("Ask your instance operator to fix it.");
	});
});
