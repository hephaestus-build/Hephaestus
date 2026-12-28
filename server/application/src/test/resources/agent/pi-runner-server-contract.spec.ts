import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";

import { practiceIndexSchema } from "../../../../../../docker/agents/practice-scripts/lib/core/runtime-inputs.ts";
import {
	admissionResponseSchema,
	parseAdmission,
} from "../../../main/resources/agent/pi-admitted-results.ts";

void test("the runner reads the assigned practice index", () => {
	const index: unknown = JSON.parse(
		readFileSync(new URL("practice-index.json", import.meta.url), "utf8"),
	);
	assert.deepEqual(practiceIndexSchema.parse(index), index);
});

void test("the runner reads the server's admission envelope", () => {
	const response: unknown = JSON.parse(
		readFileSync(new URL("admission-response.json", import.meta.url), "utf8"),
	);
	const admission = parseAdmission(response);
	assert.equal(admission.results[0]?.practiceSlug, "handles-errors");
	assert.ok(admissionResponseSchema.safeParse(response).success);
});
