import assert from "node:assert/strict";
import { test } from "node:test";
import { z } from "zod";

import { fixture, numbered, outcomes, verdicts } from "./bundled-workflow-fixture.ts";

const run = fixture("ships-a-preview-with-each-new-view");
const part = {
	title: "Swift files",
	paths: ["Balance.swift", "Host.swift", "Sample.swift"],
	sources: ["scm.pull-request.diff"],
	characters: 80,
} as const;
const views = [
	{
		name: "Balance",
		evidence: {
			path: "Balance.swift",
			line: 1,
			quote: "private struct Balance: View {",
			change: "added",
		},
	},
	{
		name: "ExampleHost",
		evidence: { path: "Host.swift", line: 1, quote: "struct ExampleHost: View {", change: "added" },
	},
];

void test("each new view reaches the preview assessment, including declarations found twice", async () => {
	for (const outcome of outcomes) {
		const { result } = await run({
			parts: [part],
			reply(options) {
				if (options.phase === "Find new views") {
					return { views: [...views, views[0]] };
				}
				const shape = z.object({ name: z.string(), evidence: z.object({ path: z.string() }) });
				const items = numbered(options).map(({ item }) => shape.parse(item));
				assert.deepEqual(items, [
					{ name: "Balance", evidence: { path: "Balance.swift" } },
					{ name: "ExampleHost", evidence: { path: "Host.swift" } },
				]);
				return verdicts(options, outcome);
			},
		});
		assert.equal(result.outcome, outcome.outcome);
	}
	const empty = await run({ parts: [part], reply: () => ({ views: [] }) });
	assert.equal(empty.result.outcome, "DOES_NOT_APPLY");
	assert.equal(empty.calls.length, 1);
});

void test("an empty Swift capture does not need a model", async () => {
	const { result, calls } = await run({ parts: [] });
	assert.equal(result.outcome, "DOES_NOT_APPLY");
	assert.equal(calls.length, 0);
});
