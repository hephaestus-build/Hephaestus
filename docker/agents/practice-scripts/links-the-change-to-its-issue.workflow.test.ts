import assert from "node:assert/strict";
import { test } from "node:test";
import { z } from "zod";

import {
	dataOf,
	fixture,
	isNotRead,
	met,
	outcomes,
	unreadIssues,
} from "./bundled-workflow-fixture.ts";

const run = fixture("links-the-change-to-its-issue");

void test("same issue number in two repositories maps to two different captured issues", async () => {
	await run({
		metadata: {
			body: "Compare other/app#42. Fixes #42. See https://forge.example/other/app/-/issues/42.",
		},
		records: {
			"commits.json": { commits: [] },
			"linked_work_items.json": {
				workItems: [
					{
						number: 42,
						title: "Foreign issue",
						url: "https://forge.example/other/app/-/issues/42",
						body: "",
					},
					{
						number: 42,
						title: "Local issue",
						url: "https://forge.example/team/app/issues/42",
						body: "",
					},
				],
			},
		},
		reply(options) {
			const schema = z.object({
				references: z.array(z.object({ text: z.string(), target: z.number() })),
			});
			assert.deepEqual(dataOf(options, schema).references, [
				{ text: "other/app#42", target: 0 },
				{ text: "#42", target: 1 },
				{ text: "https://forge.example/other/app/-/issues/42", target: 0 },
			]);
			return met;
		},
	});
});

void test("returns the scripted judgment and withholds it for a missing capture", async () => {
	for (const outcome of outcomes) {
		const { result } = await run({
			records: { "commits.json": { commits: [] }, "linked_work_items.json": { workItems: [] } },
			reply: () => outcome,
		});
		assert.equal(result.outcome, outcome.outcome);
	}
	await assert.rejects(run({}), isNotRead);
});

void test("an unread adopted issue blocks a result, while a mention does not", async () => {
	const linked = { "commits.json": { commits: [] }, "linked_work_items.json": unreadIssues };
	for (const body of ["Fixes #42", "Implements other/app#57"]) {
		await assert.rejects(run({ metadata: { body }, records: linked }), isNotRead);
	}
	const { result } = await run({
		metadata: { body: "See #42 and other/app#57." },
		records: linked,
		reply: () => outcomes[1],
	});
	assert.equal(result.outcome, "NOT_MET");
});
