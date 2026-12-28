import assert from "node:assert/strict";
import { test } from "node:test";
import { z } from "zod";

import { after, before, dataOf, fixture, met } from "./bundled-workflow-fixture.ts";

const run = fixture("defers-review-asks-into-tracked-work");
const records = {
	"linked_work_items.json": {
		workItems: [{ number: 42, title: "Add note", body: "Capture the next step." }],
	},
	"review_threads.json": {
		threads: [],
		reviewDecisions: [
			{ author: "sable", state: "APPROVED", submittedAt: after },
			{ author: "reed", state: "APPROVED", submittedAt: after },
		],
	},
	"comments.json": [
		{
			thread: 1,
			path: "Invoice.swift",
			body: "Can we add a note?",
			author: "reed",
			createdAt: before,
		},
	],
	"general_comments.json": { comments: [] },
};

void test("the judgment has review requests, later decisions and linked issue context", async () => {
	const { result } = await run({
		parts: [
			{
				title: "Totals.swift",
				paths: ["Totals.swift"],
				sources: ["scm.pull-request.diff"],
				characters: 80,
			},
		],
		records,
		reply(options) {
			const data = dataOf(
				options,
				z.object({
					discussion: z.object({
						inline: z.array(z.object({ author: z.string(), body: z.string() })),
					}),
					reviews: z.object({
						decisions: z.array(z.object({ author: z.string(), submittedAt: z.string() })),
					}),
					issues: z.object({ items: z.array(z.object({ number: z.number(), title: z.string() })) }),
					changedFiles: z.array(z.string()),
				}),
			);
			assert.deepEqual(data.discussion.inline, [{ author: "reed", body: "Can we add a note?" }]);
			assert.deepEqual(data.reviews.decisions, [
				{ author: "sable", submittedAt: after },
				{ author: "reed", submittedAt: after },
			]);
			assert.deepEqual(data.issues.items, [{ number: 42, title: "Add note" }]);
			assert.deepEqual(data.changedFiles, ["Totals.swift"]);
			return met;
		},
	});
	assert.equal(result.outcome, "MET");
});
