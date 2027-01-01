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
		const { reviewCheck } = await run({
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
		assert.equal(reviewCheck.outcome, outcome.outcome);
	}
	const empty = await run({ parts: [part], reply: () => ({ views: [] }) });
	assert.equal(empty.reviewCheck.outcome, "DOES_NOT_APPLY");
	assert.equal(empty.calls.length, 1);
});

void test("an empty Swift capture does not need a model", async () => {
	const { reviewCheck, calls } = await run({ parts: [] });
	assert.equal(reviewCheck.outcome, "DOES_NOT_APPLY");
	assert.equal(calls.length, 0);
});

void test("one discovery per part feeds a separate judgment for each author", async () => {
	const people = [
		{ id: "1", name: "Nori", roles: ["AUTHOR"] },
		{ id: "2", name: "Dana", roles: ["AUTHOR"] },
	] as const;
	const view = { ...views[0], evidence: { ...views[0]?.evidence, by: "1", call: "find" } };
	const { reviewChecks, calls } = await run({
		people,
		parts: [part, { ...part, title: "Other files" }],
		reply(options, prompt) {
			if (options.phase === "Find new views") {
				assert.doesNotMatch(prompt, /what the practice asks of person/u);
				return { views: [view] };
			}
			assert.deepEqual(
				numbered(options).map(({ item }) => item),
				[view],
			);
			return verdicts(options, prompt.includes("person 1.") ? outcomes[1] : outcomes[3]);
		},
	});
	assert.equal(calls.length, 4);
	assert.deepEqual(
		reviewChecks.map(({ person, outcome }) => [person, outcome]),
		[
			["1", "NOT_MET"],
			["2", "DOES_NOT_APPLY"],
		],
	);
});

void test("a failed discovery leaves coverage open but preserves confirmed findings", async () => {
	for (const verdict of [outcomes[0], outcomes[1]]) {
		const { reviewCheck } = await run({
			parts: [part, { ...part, title: "Unread" }],
			reply(options) {
				if (options.label === "Unread") {
					throw new Error("Read failed");
				}
				return options.phase === "Find new views" ? { views } : verdicts(options, verdict);
			},
		});
		assert.equal(
			reviewCheck.outcome,
			verdict.outcome === "MET" ? "COULD_NOT_DETERMINE" : "NOT_MET",
		);
	}
});
