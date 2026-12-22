import { describe, expect, it } from "vitest";

import {
	IntegrationKindSchema,
	SyncJobStatusSchema,
	SyncJobTriggerSchema,
	SyncJobTypeSchema,
} from "@/api/schemas.gen";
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
		["integration icon", Object.keys(KIND_ICON), IntegrationKindSchema],
	] as const)("the %s registry covers the API examples", (_name, keys, schema) => {
		expect([...keys].sort()).toStrictEqual([...schema.examples].sort());
	});
});
