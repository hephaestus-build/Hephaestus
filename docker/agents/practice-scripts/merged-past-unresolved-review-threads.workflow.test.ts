import assert from "node:assert/strict";
import { test } from "node:test";
import { z } from "zod";

import { after, before, checkAnswer, dataOf, fixture, met } from "./bundled-workflow-fixture.ts";

const run = fixture("merged-past-unresolved-review-threads");

void test("a resolution one minute after merge leaves the old thread open at merge", async () => {
	await run({
		records: {
			"review_threads.json": {
				reviewDecisions: [],
				threads: [
					{ id: 2, state: "RESOLVED", createdAt: before, resolvedAt: after },
					{ id: 3, state: "UNRESOLVED", createdAt: after },
				],
			},
			"comments.json": [],
			"general_comments.json": { comments: [] },
		},
		async reply(options) {
			const { threads } = dataOf(
				options,
				z.object({ threads: z.array(z.object({ status: z.string() })) }),
			);
			assert.deepEqual(
				threads.map(({ status }) => status),
				["open", "not opened"],
			);
			const answer = { threads: [{ index: 0, assessment: "Open." }], result: met };
			assert.equal(await checkAnswer(options, answer), "Assess each captured thread once.");
			return { ...answer, threads: [...answer.threads, { index: 1, assessment: "Later." }] };
		},
	});
});
