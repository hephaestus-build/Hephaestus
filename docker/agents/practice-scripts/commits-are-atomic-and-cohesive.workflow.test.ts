import assert from "node:assert/strict";
import { test } from "node:test";
import { z } from "zod";

import {
	commit,
	doubt,
	fixture,
	numbered,
	place,
	finding,
	verdicts,
} from "./bundled-workflow-fixture.ts";

const run = fixture("commits-are-atomic-and-cohesive");
const records = {
	"commits.json": {
		commits: [
			commit("b", {
				message: "Merge invoice totals",
				files: [{ path: "Invoice.swift", status: "added" }],
			}),
			commit("c", { files: [{ path: "Guide.md", status: "added" }] }),
		],
	},
};

void test("the captured file paths stay with their own commits through assessment", async () => {
	for (const { answer, expected } of [
		{ answer: { says: "COHESIVE", evidence: [place] }, expected: "MET" },
		{ answer: { says: "MIXED", finding }, expected: "NOT_MET" },
		{ answer: { says: "UNSURE", ...doubt }, expected: "COULD_NOT_DETERMINE" },
	] as const) {
		const { reviewCheck } = await run({
			records,
			reply(options) {
				const shape = z.object({ files: z.array(z.object({ path: z.string() })) });
				assert.deepEqual(
					numbered(options).map(({ item }) => shape.parse(item).files[0]?.path),
					["Invoice.swift", "Guide.md"],
				);
				return verdicts(options, answer);
			},
		});
		assert.equal(reviewCheck.outcome, expected);
		if (reviewCheck.outcome === "NOT_MET") {
			assert.equal(reviewCheck.findings.length, 2);
		}
	}
	const empty = await run({ records: { "commits.json": { commits: [] } } });
	assert.equal(empty.reviewCheck.outcome, "DOES_NOT_APPLY");
});
