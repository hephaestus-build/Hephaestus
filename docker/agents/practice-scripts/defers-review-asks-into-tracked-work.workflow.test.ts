import assert from "node:assert/strict";
import { test } from "node:test";
import { z } from "zod";

import { after, before, dataOf, fixture, met, patch } from "./bundled-workflow-fixture.ts";

const run = fixture("defers-review-asks-into-tracked-work");

void test("a later approval from another reviewer is not a decision by the requester", async () => {
	await run({
		diff: patch("Totals.swift", "let total = invoice.balance"),
		records: {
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
		},
		reply(options) {
			const schema = z.object({
				requests: z.array(
					z.object({
						anchorFileChanged: z.boolean(),
						laterReviewerDecisions: z.array(z.object({ author: z.string() })),
					}),
				),
			});
			assert.deepEqual(dataOf(options, schema).requests, [
				{ anchorFileChanged: false, laterReviewerDecisions: [{ author: "reed" }] },
			]);
			return {
				notes: [{ index: 0, assessment: "Assess the request in the changed code." }],
				result: met,
			};
		},
	});
});
