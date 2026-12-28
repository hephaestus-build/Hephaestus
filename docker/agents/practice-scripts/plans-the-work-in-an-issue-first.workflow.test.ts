import assert from "node:assert/strict";
import { test } from "node:test";
import { z } from "zod";

import {
	after,
	before,
	commit,
	dataOf,
	fixture,
	merge,
	met,
	sha,
} from "./bundled-workflow-fixture.ts";

const run = fixture("plans-the-work-in-an-issue-first");
const runWith = async (
	firstDate: string,
	reply: (value: {
		firstCommit: { sha: string } | null;
		items: { openedNoLaterThanFirstCommit: boolean | null }[];
	}) => void,
) =>
	run({
		records: {
			"commits.json": {
				commits: [
					commit("b", { authoredAt: after }),
					commit("c", { authoredAt: firstDate, committedAt: after }),
				],
			},
			"linked_work_items.json": {
				workItems: [{ number: 42, title: "Show invoice balance", body: "", createdAt: merge }],
			},
		},
		reply(options) {
			reply(
				dataOf(
					options,
					z.object({
						firstCommit: z.object({ sha: z.string() }).nullable(),
						items: z.array(z.object({ openedNoLaterThanFirstCommit: z.boolean().nullable() })),
					}),
				),
			);
			return met;
		},
	});

void test("uses the earliest author date, even out of order, and does not substitute a commit date", async () => {
	await runWith(before, ({ firstCommit, items }) => {
		assert.equal(firstCommit?.sha, sha("c"));
		assert.deepEqual(items, [{ openedNoLaterThanFirstCommit: false }]);
	});
	await runWith("", ({ firstCommit, items }) => {
		assert.equal(firstCommit, null);
		assert.deepEqual(items, [{ openedNoLaterThanFirstCommit: null }]);
	});
});
