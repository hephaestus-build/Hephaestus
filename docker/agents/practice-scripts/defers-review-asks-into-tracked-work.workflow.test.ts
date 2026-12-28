import assert from "node:assert/strict";
import { test } from "node:test";
import { z } from "zod";

import {
	after,
	before,
	fixture,
	isNotRead,
	numbered,
	outcomes,
	patch,
	verdicts,
	unreadIssues,
} from "./bundled-workflow-fixture.ts";

const run = fixture("defers-review-asks-into-tracked-work");
const records = {
	"linked_work_items.json": { workItems: [] },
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

void test("only the requester’s later approval accompanies the captured ask", async () => {
	for (const outcome of outcomes) {
		const { result } = await run({
			diff: patch("Totals.swift", "let total = invoice.balance"),
			records,
			reply(options) {
				const shape = z.object({
					anchorFileChanged: z.boolean(),
					laterReviewerDecisions: z.array(z.object({ author: z.string() })),
				});
				assert.deepEqual(
					numbered(options).map(({ item }) => shape.parse(item)),
					[{ anchorFileChanged: false, laterReviewerDecisions: [{ author: "reed" }] }],
				);
				return verdicts(options, outcome);
			},
		});
		assert.equal(result.outcome, outcome.outcome);
	}
	await assert.rejects(run({}), isNotRead);
});

void test("an unread adopted issue blocks a result, while a mention does not", async () => {
	const linked = { ...records, "linked_work_items.json": unreadIssues };
	for (const body of ["Fixes #42", "Implements other/app#57"]) {
		await assert.rejects(
			run({
				metadata: { body },
				records: linked,
				reply: (options) => verdicts(options, outcomes[1]),
			}),
			isNotRead,
		);
	}
	const settled = await run({
		metadata: { body: "Fixes #42" },
		records: linked,
		reply: (options) => verdicts(options, outcomes[0]),
	});
	assert.equal(settled.result.outcome, "MET");
	const { result } = await run({
		metadata: { body: "See #42 and other/app#57." },
		records: linked,
		reply: (options) => verdicts(options, outcomes[1]),
	});
	assert.equal(result.outcome, "NOT_MET");
});
