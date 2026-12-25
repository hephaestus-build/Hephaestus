import { strict as assert } from "node:assert";
import { test } from "node:test";

import { unnamedInputs } from "./promises/workspace-inputs.ts";

const operation = (method: string, properties: Record<string, unknown>) => ({
	method,
	route: "/workspaces/{workspaceSlug}/onboarding/me/ai-choice",
	name: `${method} /workspaces/{workspaceSlug}/onboarding/me/ai-choice`,
	parameters: [],
	body: { type: "object", properties },
});

void test("the check lists every input about which the promise tests know nothing", () => {
	const text = { type: "string" };
	assert.deepEqual(
		unnamedInputs([
			// A record, words of the person, and two new names.
			operation("PUT", { connectionId: text, title: text, firstNew: text }),
			operation("POST", { secondNew: text }),
		]),
		[
			"PUT /workspaces/{workspaceSlug}/onboarding/me/ai-choice body firstNew",
			"POST /workspaces/{workspaceSlug}/onboarding/me/ai-choice body secondNew",
		],
	);
});
