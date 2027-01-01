import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import { z } from "zod";
import { fixture, met } from "./bundled-workflow-fixture.ts";

const run = fixture("closed-issue-outcome-recorded");
const example = new URL(
	"../../../server/application/src/test/resources/practice-results/work-records/scm.issue.json",
	import.meta.url,
);
const { work } = z
	.object({ work: z.record(z.string(), z.unknown()) })
	.parse(JSON.parse(readFileSync(example, "utf8")));
const primary = (state: string) => ({
	kind: "scm.issue",
	name: "metadata.json",
	value: { ...work, state },
});
const part = {
	title: "Issue",
	paths: ["context/description.md"],
	sources: ["scm.issue.core"],
	characters: 50,
} as const;

void test("an open issue and an unknown state need no model and give different checks", async () => {
	for (const state of ["OPEN", "UNKNOWN"]) {
		const { reviewCheck, calls } = await run({ primary: primary(state) });
		assert.equal(calls.length, 0);
		assert.equal(reviewCheck.outcome, state === "OPEN" ? "DOES_NOT_APPLY" : "COULD_NOT_DETERMINE");
		assert.equal(reviewCheck.evidence?.[0]?.quote, JSON.stringify(state));
	}
});

void test("the closed state alone cannot account for an outcome but a later comment can", async () => {
	const input = { primary: primary("CLOSED"), parts: [part] };
	const rejected = await run({ ...input, reply: () => met });
	assert.deepEqual(rejected.reviewChecks, []);
	assert.match(rejected.corrections[0] ?? "", /body or discussion/u);
	const comment = {
		path: "context/comments.json#/2/body",
		quote: "Export deferred to #64",
		line: 1,
		call: "read",
	};
	const { reviewCheck } = await run({
		...input,
		parts: [part, { ...part, title: "Discussion" }],
		reply(options) {
			if (options.phase === "Read the issue and discussion") {
				return { statements: options.label === "Discussion" ? [comment] : [] };
			}
			assert.deepEqual(z.object({ notes: z.array(z.json()) }).parse(options.data).notes, [
				{ statements: [] },
				{ statements: [comment] },
			]);
			return { ...met, evidence: [comment] };
		},
	});
	assert.equal(reviewCheck.outcome, "MET");
	assert.deepEqual(reviewCheck.evidence, [comment]);
});

void test("an unread discussion cannot support an omission", async () => {
	await assert.rejects(
		run({
			primary: primary("CLOSED"),
			parts: [part, { ...part, title: "Discussion" }],
			reply(options) {
				if (options.label === "Discussion") {
					throw new Error("Unread");
				}
				return { statements: [] };
			},
		}),
		/whole issue/u,
	);
});
