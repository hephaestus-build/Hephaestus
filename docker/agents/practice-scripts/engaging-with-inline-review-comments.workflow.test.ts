import assert from "node:assert/strict";
import { test } from "node:test";
import { z } from "zod";

import {
	after,
	before,
	commit,
	fixture,
	isNotRead,
	numbered,
	outcomes,
	verdicts,
} from "./bundled-workflow-fixture.ts";

const run = fixture("engaging-with-inline-review-comments");
const records = {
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
};

void test("only same-thread author replies and later commits accompany the captured ask", async () => {
	for (const outcome of outcomes) {
		const { result } = await run({
			records,
			reply(options) {
				const shape = z.object({ replies: z.array(z.number()), laterCommits: z.array(z.number()) });
				assert.deepEqual(
					numbered(options).map(({ item }) => shape.parse(item)),
					[{ replies: [2], laterCommits: [1] }],
				);
				return verdicts(options, outcome);
			},
		});
		assert.equal(result.outcome, outcome.outcome);
	}
	const { "commits.json": omitted, ...withoutCommits } = records;
	assert.equal(omitted.commits.length, 2);
	await assert.rejects(
		run({ records: withoutCommits, reply: (options) => verdicts(options, outcomes[1]) }),
		isNotRead,
	);
});
