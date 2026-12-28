import assert from "node:assert/strict";
import { test } from "node:test";
import { z } from "zod";

import {
	after,
	before,
	commit,
	dataOf,
	fixture,
	isNotRead,
	outcomes,
	merge,
	met,
	sha,
	unreadIssues,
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

void test("returns the scripted judgment and withholds it for a missing capture", async () => {
	for (const outcome of outcomes) {
		const { result } = await run({
			records: { "commits.json": { commits: [] }, "linked_work_items.json": { workItems: [] } },
			reply: () => outcome,
		});
		assert.equal(result.outcome, outcome.outcome);
	}
	await assert.rejects(run({}), isNotRead);
});

void test("an unread adopted issue blocks a result, while a mention does not", async () => {
	const linked = { "commits.json": { commits: [] }, "linked_work_items.json": unreadIssues };
	for (const body of ["Fixes #42", "Implements other/app#57"]) {
		await assert.rejects(run({ metadata: { body }, records: linked }), isNotRead);
	}
	const { result } = await run({
		metadata: { body: "See #42 and other/app#57." },
		records: linked,
		reply: () => outcomes[1],
	});
	assert.equal(result.outcome, "NOT_MET");
});
