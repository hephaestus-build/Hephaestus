import assert from "node:assert/strict";
import { test } from "node:test";
import { z } from "zod";

import { checkAnswer, commit, dataOf, fixture, met, sha } from "./bundled-workflow-fixture.ts";

const run = fixture("commit-subjects-explain-each-change");

void test("a two-parent merge is excluded and each authored commit needs an assessment", async () => {
	await run({
		records: {
			"commits.json": { commits: [commit("b"), commit("c", { parents: [sha("a"), sha("b")] })] },
		},
		async reply(options) {
			const { commits } = dataOf(
				options,
				z.object({ commits: z.array(z.object({ sha: z.string(), subject: z.string() })) }),
			);
			assert.deepEqual(commits, [{ sha: sha("b"), subject: "Show invoice balance" }]);
			assert.equal(
				await checkAnswer(options, { commits: [], result: met }),
				"Assess each listed commit once.",
			);
			return { commits: [{ sha: sha("b"), assessment: "Names the change." }], result: met };
		},
	});
});
