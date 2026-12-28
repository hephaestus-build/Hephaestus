import assert from "node:assert/strict";
import { test } from "node:test";
import { z } from "zod";

import { after, before, commit, dataOf, fixture, met } from "./bundled-workflow-fixture.ts";

const run = fixture("engaging-with-inline-review-comments");

void test("same-thread author replies and later commits are separated from unrelated and earlier activity", async () => {
	await run({
		records: {
			"review_threads.json": { threads: [], reviewDecisions: [] },
			"comments.json": [
				{
					thread: 1,
					path: "App.swift",
					body: "Can this show the balance?",
					author: "reed",
					createdAt: before,
				},
				{ thread: 2, path: "App.swift", body: "Done.", author: "nori", createdAt: after },
				{ thread: 1, path: "App.swift", body: "Added it.", author: "nori", createdAt: after },
			],
			"general_comments.json": { comments: [] },
			"commits.json": { commits: [commit("a"), commit("b", { committedAt: after })] },
		},
		reply(options) {
			const schema = z.object({
				requests: z.array(
					z.object({ replies: z.array(z.number()), laterCommits: z.array(z.number()) }),
				),
			});
			assert.deepEqual(dataOf(options, schema).requests, [{ replies: [2], laterCommits: [1] }]);
			return {
				notes: [{ index: 0, assessment: "The author replied in the thread." }],
				result: met,
			};
		},
	});
});
