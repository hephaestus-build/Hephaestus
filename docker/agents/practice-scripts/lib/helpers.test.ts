import assert from "node:assert/strict";
import test from "node:test";

import { agent, judge, parallel, pipeline, decideEach, perPerson, z } from "./index.ts";
import { save } from "./review.ts";
import { bindWorkflow } from "./runtime.ts";
import type { Practice } from "./workflow.ts";

void test("branches keep their order and report one failure each", async () => {
	const errors: string[] = [];
	const saved: unknown[] = [];
	const delivered: unknown[] = [];
	bindWorkflow({
		work: {
			kind: "conversation",
			name: "thread",
			parts: async () => [],
			as: () => {
				throw new Error("Unexpected fake runtime call.");
			},
		},
		budget: { total: null, spent: () => 0, remaining: () => Infinity },
		dataBytes: 10_000,
		workBytes: () => 0,
		log: () => undefined,
		failed: (label, error) => {
			errors.push(`${label} ${String(error)}`);
		},
		save: async (reviewChecks) => {
			saved.push(...reviewChecks);
		},
		workflow: async () => {
			throw new Error("Unexpected fake runtime call.");
		},
		agent: async (prompt, options) => {
			if (prompt === "bad") {
				throw new Error("offline");
			}
			delivered.push(options?.data);
			return options?.schema
				? {
						verdicts: [
							{ number: 2, verdict: "b" },
							{ number: 1, verdict: "a" },
						],
					}
				: prompt;
		},
	});
	assert.deepEqual(
		await parallel([async () => agent("bad", { label: "read" }), async () => agent("ok")]),
		[null, "ok"],
	);
	assert.deepEqual(
		await pipeline(
			["ok", "bad"],
			async (value) => agent(value),
			async (value) => value.length,
		),
		[2, null],
	);
	assert.equal(errors.length, 2);
	assert.match(errors[0] ?? "", /read.*offline/u);
	assert.deepEqual(await decideEach("check", [1, 2], { schema: z.string() }), [
		{ item: 1, verdict: "a" },
		{ item: 2, verdict: "b" },
	]);
	const reviewer = {
		key: "leaves-useful-specific-review-comments",
		name: "Leave useful review comments",
		text: "Say what the author can change.",
		workflow: "default",
		people: [
			{ id: "123", name: "Cam", roles: ["REVIEWER"] },
			{ id: "456", name: "Dana", roles: ["REVIEWER"] },
		],
		sources: [],
	} satisfies Practice;
	const reviewChecks = await perPerson(
		[reviewer, { ...reviewer, key: "whole-work", people: [] }, { ...reviewer, key: "failed" }],
		async (practice, person) => {
			if (practice.key === "failed" && person?.id === "456") {
				throw new Error("offline");
			}
			return { outcome: "MET", reason: "Yes." };
		},
	);
	assert.deepEqual(
		reviewChecks.map(({ practice, person }) => [practice, person]),
		[
			[reviewer.key, "123"],
			[reviewer.key, "456"],
			["whole-work", null],
			["failed", "123"],
		],
	);
	assert.equal(errors.at(-1), "failed: 456 Error: offline");
	await agent("json", { data: { count: 2, empty: undefined } });
	assert.deepEqual(delivered.at(-1), { count: 2 });
	await assert.rejects(agent("json", { data: { count: 2n } }), /data.*JSON/u);
	const task = judge(
		{ key: "x", name: "x", workflow: "x", text: "check", people: [], sources: [] },
		{ id: "123", name: "evil", roles: ["AUTHOR"] },
	);
	assert.match(task, /123/u);
	assert.doesNotMatch(task, /evil/u);
	await save([{ outcome: "MET", reason: "yes" }]);
	assert.deepEqual(saved, [{ outcome: "MET", reason: "yes" }]);
});
