import assert from "node:assert/strict";
import { test } from "node:test";
import { z } from "zod";

import { commit, fixture, numbered, finding, sha, verdicts } from "./bundled-workflow-fixture.ts";

const run = fixture("commit-subjects-explain-each-change");
const human = commit("b", { message: "Merge branch names in the filter\nWith sample data" });
const merged = commit("c", { parents: [sha("a"), sha("b")] });

void test("a two-parent merge is excluded and each authored commit needs an assessment", async () => {
	const records = { "commits.json": { commits: [human, merged] } };
	for (const [reply, expected] of [
		[{ says: "VAGUE", finding }, "NOT_MET"],
		[{ says: "SPECIFIC" }, "MET"],
	] as const) {
		const { reviewCheck } = await run({
			records,
			reply(options) {
				const shape = z.object({ sha: z.string(), subject: z.string() });
				assert.deepEqual(
					numbered(options).map(({ item }) => shape.parse(item)),
					[{ sha: sha("b"), subject: "Merge branch names in the filter" }],
				);
				return verdicts(options, reply);
			},
		});
		assert.equal(reviewCheck.outcome, expected);
	}
});

void test("a series of merges has no authored subjects", async () => {
	const { reviewCheck } = await run({ records: { "commits.json": { commits: [merged] } } });
	assert.equal(reviewCheck.outcome, "DOES_NOT_APPLY");
});

void test("a root commit has a subject to assess, but a missing parent list stops assessment", async () => {
	const root = await run({
		records: { "commits.json": { commits: [{ ...human, parents: [] }] } },
		reply: (options) => verdicts(options, { says: "SPECIFIC" }),
	});
	assert.equal(root.reviewCheck.outcome, "MET");

	const missing = await run({
		records: { "commits.json": { commits: [{ ...human, parents: undefined }, merged] } },
	});
	assert.deepEqual(missing.calls, []);
	assert.deepEqual(missing.reviewChecks, []);
});
