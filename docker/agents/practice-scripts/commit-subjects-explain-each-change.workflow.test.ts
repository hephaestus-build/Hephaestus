import assert from "node:assert/strict";
import { test } from "node:test";
import { z } from "zod";

import {
	commit,
	fixture,
	isNotRead,
	numbered,
	problem,
	sha,
	verdicts,
} from "./bundled-workflow-fixture.ts";

const run = fixture("commit-subjects-explain-each-change");
const human = commit("b");
const merged = commit("c", { parents: [sha("a"), sha("b")] });

void test("a two-parent merge is excluded and each authored commit needs an assessment", async () => {
	const records = { "commits.json": { commits: [human, merged] } };
	for (const [reply, expected] of [
		[{ says: "VAGUE", problem }, "NOT_MET"],
		[{ says: "SPECIFIC" }, "MET"],
	] as const) {
		const { result } = await run({
			records,
			reply(options) {
				const shape = z.object({ sha: z.string(), subject: z.string() });
				assert.deepEqual(
					numbered(options).map(({ item }) => shape.parse(item)),
					[{ sha: sha("b"), subject: "Show invoice balance" }],
				);
				return verdicts(options, reply);
			},
		});
		assert.equal(result.outcome, expected);
	}
	await assert.rejects(run({ records, reply: () => ({ verdicts: [] }) }), /exactly one verdict/u);
});

void test("a series of merges has no authored subjects and a missing record is a capture gap", async () => {
	const { result } = await run({ records: { "commits.json": { commits: [merged] } } });
	assert.equal(result.outcome, "DOES_NOT_APPLY");
	await assert.rejects(run({}), isNotRead);
});
