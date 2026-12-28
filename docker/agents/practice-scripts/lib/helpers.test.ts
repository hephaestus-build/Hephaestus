import assert from "node:assert/strict";
import test from "node:test";

import { agent, judge, parallel, pipeline, decideEach, z } from "./index.ts";
import { save } from "./review.ts";
import { bindWorkflow } from "./runtime.ts";

test("branches keep their order and report one failure each", async () => {
	const errors: string[] = [];
	const saved: unknown[] = [];
	bindWorkflow({
		work: {
			kind: "chat.thread",
			name: "thread",
			parts: async () => [],
			as: () => {
				throw new Error();
			},
		},
		budget: { total: null, spent: () => 0, remaining: () => Infinity },
		dataBytes: 10000,
		workBytes: () => 0,
		log: () => undefined,
		failed: (label, error) => errors.push(label + " " + String(error)),
		save: async (results) => {
			saved.push(...results);
		},
		workflow: async () => {
			throw new Error();
		},
		agent: async (prompt, options) => {
			if (prompt === "bad") throw new Error("offline");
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
	assert.deepEqual(await parallel([() => agent("bad", { label: "read" }), () => agent("ok")]), [
		null,
		"ok",
	]);
	assert.deepEqual(
		await pipeline(
			["ok", "bad"],
			async (value) => agent(value),
			async (value) => value.length,
		),
		[2, null],
	);
	assert.equal(errors.length, 2);
	assert.match(errors[0] ?? "", /read.*offline/);
	assert.deepEqual(await decideEach("check", [1, 2], { schema: z.string() }), [
		{ item: 1, verdict: "a" },
		{ item: 2, verdict: "b" },
	]);
	const task = judge(
		{ key: "x", name: "x", workflow: "x", text: "check", people: [], sources: [] },
		{ id: "123", name: "evil", roles: ["AUTHOR"] },
	);
	assert.match(task, /123/);
	assert.doesNotMatch(task, /evil/);
	await save([{ outcome: "MET", reason: "yes" }]);
	assert.deepEqual(saved, [{ outcome: "MET", reason: "yes" }]);
});
