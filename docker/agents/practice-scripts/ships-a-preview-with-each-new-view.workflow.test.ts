import assert from "node:assert/strict";
import { test } from "node:test";
import { z } from "zod";

import { fixture, numbered, outcomes, patch, verdicts } from "./bundled-workflow-fixture.ts";

const run = fixture("ships-a-preview-with-each-new-view");
const part = {
	title: "Invoice views",
	paths: ["Balance.swift", "Host.swift", "Sample.swift"],
	characters: 100,
	sources: ["scm.pull-request.diff"],
} as const;
const diff =
	patch(
		"Balance.swift",
		"private struct Balance: View {",
		"  var body: some View { Text(credit) }",
		"}",
	) +
	patch(
		"Host.swift",
		"struct ExampleHost: View {",
		'  var body: some View { Balance(credit: "25") }',
		"}",
	) +
	patch("Sample.swift", "#Preview {", "  ExampleHost()", "}");
const views = [
	{
		name: "Balance",
		evidence: {
			path: "Balance.swift",
			line: 1,
			quote: "private struct Balance: View {",
			added: true,
		},
	},
	{
		name: "ExampleHost",
		evidence: { path: "Host.swift", line: 1, quote: "struct ExampleHost: View {", added: true },
	},
];

void test("a preview can cover a new view by rendering its host from another file", async () => {
	for (const outcome of outcomes) {
		const { result } = await run({
			parts: [part],
			diff,
			reply(options) {
				if (options.phase === "Find new views") {
					return { views };
				}
				const shape = z.object({
					name: z.string(),
					references: z.array(z.object({ possibleHost: z.string().nullable() })),
					previews: z.array(z.object({ marker: z.object({ path: z.string() }) })),
				});
				const items = numbered(options).map(({ item }) => shape.parse(item));
				assert.deepEqual(items[0], {
					name: "Balance",
					references: [{ possibleHost: "ExampleHost" }],
					previews: [{ marker: { path: "Sample.swift" } }],
				});
				return verdicts(options, outcome);
			},
		});
		assert.equal(result.outcome, outcome.outcome);
	}
	const empty = await run({ parts: [part], diff, reply: () => ({ views: [] }) });
	assert.equal(empty.result.outcome, "DOES_NOT_APPLY");
	assert.equal(empty.calls.length, 1);
});

void test("a change with no Swift paths does not need a model", async () => {
	const { result, calls } = await run({ diff: patch("Invoice.md", "Example invoice") });
	assert.equal(result.outcome, "DOES_NOT_APPLY");
	assert.equal(calls.length, 0);
});
