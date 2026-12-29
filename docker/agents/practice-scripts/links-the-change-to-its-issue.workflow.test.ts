import assert from "node:assert/strict";
import { test } from "node:test";
import { z } from "zod";

import { commit, dataOf, fixture, met } from "./bundled-workflow-fixture.ts";

const run = fixture("links-the-change-to-its-issue");

void test("each occurrence quotes its own field and keeps the captured target even without a URL", async () => {
	const marker = "A message that Hephaestus may not read.";
	const local = { number: 42, local: true };
	const body = "other/app#42 and #42";
	await run({
		metadata: { title: "Fix #42", body, source_branch: "42-change" },
		records: {
			"commits.json": {
				commits: [
					commit("a"),
					commit("b", {
						message: "See #42",
						references: [{ ...local, field: "message", start: 4, end: 7 }],
					}),
				],
			},
			"linked_work_items.json": {
				workItems: [
					{
						number: 42,
						title: "Other issue",
						body: "",
						url: "https://forge.example/other/app/issues/42",
					},
					{ ...local, title: marker, body: marker },
				],
				references: [
					{ ...local, field: "title", start: 4, end: 7 },
					{ number: 42, local: false, field: "body", start: 0, end: 12 },
					{ ...local, field: "body", start: 17, end: 20 },
					{ ...local, field: "source_branch", start: 0, end: 3 },
				],
			},
		},
		reply(options) {
			const schema = z.object({
				items: z.array(z.object({ leftOut: z.boolean().optional() })),
				references: z.array(
					z.object({
						text: z.string(),
						target: z.number().optional(),
						evidence: z.object({ path: z.string(), line: z.number(), quote: z.string() }),
					}),
				),
			});
			const { items, references } = dataOf(options, schema);
			assert.equal(items[1]?.leftOut, true);
			assert.deepEqual(
				references.map(({ text, target, evidence }) => [
					text,
					target,
					evidence.path,
					evidence.line,
					evidence.quote,
				]),
				[
					["#42", 1, "context/metadata.json", 11, "#42"],
					["other/app#42", undefined, "context/metadata.json", 12, "other/app#42"],
					["#42", 1, "context/metadata.json", 12, "#42"],
					["42-", 1, "context/metadata.json", 8, "42-"],
					["#42", 1, "context/commits.json", 16, "#42"],
				],
			);
			return met;
		},
	});
});

void test("a link in the title can be judged without the commit record", async () => {
	await run({
		metadata: { title: "Fix #7" },
		records: {
			"linked_work_items.json": {
				workItems: [{ local: true, number: 7, title: "Issue", body: "" }],
				references: [{ field: "title", start: 4, end: 6, number: 7, local: true }],
			},
		},
		reply(options) {
			const { references } = dataOf(
				options,
				z.object({ references: z.array(z.object({ text: z.string(), target: z.number() })) }),
			);
			assert.deepEqual(references, [{ text: "#7", target: 0 }]);
			return met;
		},
	});
});
