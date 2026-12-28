import assert from "node:assert/strict";
import { test } from "node:test";

// oxlint-disable-next-line import/no-unassigned-import -- Registers the workflow package resolver.
import "./bundled-workflow-fixture.ts";

import { bindWorkflow } from "./lib/runtime.ts";
import type { Practice } from "./lib/workflow.ts";

void test("the default workflow judges two reviewers of one practice", async () => {
	const prompts: string[] = [];
	bindWorkflow({
		work: {
			kind: "scm.pull_request_review",
			name: "Invoice review",
			parts: async () => [],
			as: () => {
				throw new Error("Unexpected typed record read.");
			},
		},
		budget: { total: null, spent: () => 0, remaining: () => Infinity },
		dataBytes: 10_000,
		workBytes: () => 0,
		log: () => undefined,
		failed: (_label, error) => {
			throw error;
		},
		save: async () => {
			throw new Error("Unexpected result save.");
		},
		workflow: async () => {
			throw new Error("Unexpected workflow call.");
		},
		agent: async (prompt) => {
			prompts.push(prompt);
			return { outcome: "MET", reason: "The comment says what to change." };
		},
	});
	const { default: review } =
		// oxlint-disable-next-line import/no-relative-parent-imports -- Exercise the shipped workflow with the fixture runtime.
		await import("../../../server/application/src/main/resources/workflows/default.ts");
	const practice = {
		key: "leaves-useful-specific-review-comments",
		name: "Leave useful review comments",
		text: "Name a concrete change in the review.",
		workflow: "default",
		people: [
			{ id: "a1", name: "Cam", roles: ["REVIEWER"] },
			{ id: "b2", name: "Dana", roles: ["REVIEWER"] },
		],
		sources: [],
	} satisfies Practice;
	const results = await review({ practices: [practice], people: practice.people });

	assert.match(prompts[0] ?? "", /Judge the work of person a1\./u);
	assert.match(prompts[1] ?? "", /Judge the work of person b2\./u);
	assert.deepEqual(
		results.map(({ practice: key, person }) => [key, person]),
		[
			[practice.key, "a1"],
			[practice.key, "b2"],
		],
	);
});
