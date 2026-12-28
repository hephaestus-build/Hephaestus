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
} from "./bundled-workflow-fixture.ts";

const run = fixture("merged-past-unresolved-review-threads");
const records = {
	"review_threads.json": {
		reviewDecisions: [],
		threads: [
			{ id: 2, state: "RESOLVED", createdAt: before, resolvedAt: after },
			{ id: 3, state: "UNRESOLVED", createdAt: after },
		],
	},
	"comments.json": [],
	"general_comments.json": { comments: [] },
};

void test("a resolution one minute after merge leaves the old thread open at merge", async () => {
	for (const answer of outcomes.slice(0, 3)) {
		const { result } = await run({
			records,
			reply(options) {
				const expected = z.object({ status: z.string() });
				const items = numbered(options);
				assert.deepEqual(
					items.map(({ item }) => expected.parse(item).status),
					["open", "not opened"],
				);
				return {
					verdicts: items.map(({ number }) => ({
						number,
						verdict: number === 1 ? answer : outcomes[3],
					})),
				};
			},
		});
		assert.equal(result.outcome, answer.outcome);
	}
});

void test("unmerged changes need no review record and a cut record for a merge yields no result", async () => {
	const { result } = await run({ metadata: { is_merged: false, state: "OPEN" } });
	assert.equal(result.outcome, "DOES_NOT_APPLY");
	await assert.rejects(
		run({
			records: {
				...records,
				"review_threads.json": {
					truncated: true,
					threads: [],
					reviewDecisions: [{ author: "reed", state: "CHANGES_REQUESTED", submittedAt: before }],
				},
			},
		}),
		isNotRead,
	);
});

void test("a current resolution without a date does not establish a closed gate at merge", async () => {
	const { result } = await run({
		records: {
			...records,
			"review_threads.json": {
				reviewDecisions: [],
				threads: [{ id: 2, state: "RESOLVED", createdAt: before }],
			},
		},
		reply(options) {
			const shape = z.object({ status: z.string() });
			const items = numbered(options);
			assert.deepEqual(
				items.map(({ item }) => shape.parse(item).status),
				["unknown"],
			);
			return { verdicts: [{ number: 1, verdict: outcomes[2] }] };
		},
	});
	assert.equal(result.outcome, "COULD_NOT_DETERMINE");
});
