import assert from "node:assert/strict";
import { test } from "node:test";
import { z } from "zod";

import { checkAnswer, commit, dataOf, fixture, met, sha } from "./bundled-workflow-fixture.ts";

const run = fixture("commits-are-atomic-and-cohesive");

void test("commit paths stay with their own commits and duplicate assessments cannot cover another commit", async () => {
	const shape = z.object({
		commits: z.array(z.object({ files: z.array(z.object({ path: z.string() })) })),
	});
	await run({
		records: {
			"commits.json": {
				commits: [
					commit("b", {
						files: [{ path: "Invoice.swift", status: "added", added: 2, removed: 0 }],
					}),
					commit("c", { files: [{ path: "Guide.md", status: "added", added: 2, removed: 0 }] }),
				],
			},
		},
		async reply(options) {
			const { commits } = dataOf(options, shape);
			assert.deepEqual(
				commits.map(({ files }) => files[0]?.path),
				["Invoice.swift", "Guide.md"],
			);
			const first = { sha: sha("b"), assessment: "About the invoice." };
			assert.equal(
				await checkAnswer(options, { commits: [first, first], result: met }),
				"Assess each listed commit once.",
			);
			return { commits: [first, { sha: sha("c"), assessment: "About the docs." }], result: met };
		},
	});
});
