import assert from "node:assert/strict";
import { test } from "node:test";
import { z } from "zod";

import { after, dataOf, fixture, met } from "./bundled-workflow-fixture.ts";

const run = fixture("merge-confirms-the-linked-issue-outcome");

void test("a recorded confirmation can follow the merge and an undated comment is not placed before it", async () => {
	await run({
		records: {
			"linked_work_items.json": {
				workItems: [{ number: 42, title: "Export balance", body: "- [ ] Export balance" }],
			},
			"general_comments.json": {
				comments: [
					{ author: "nori", createdAt: after, body: "The balance export shipped." },
					{ author: "sable", body: "I saw it." },
				],
			},
		},
		reply(options) {
			const schema = z.object({
				discussion: z.array(
					z.object({ afterMerge: z.boolean().nullable(), byAuthor: z.boolean() }),
				),
			});
			assert.deepEqual(dataOf(options, schema).discussion, [
				{ afterMerge: true, byAuthor: true },
				{ afterMerge: null, byAuthor: false },
			]);
			return met;
		},
	});
});
