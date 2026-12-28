import assert from "node:assert/strict";
import { test } from "node:test";
import { z } from "zod";

import { dataOf, fixture, isNotRead, met, outcomes, patch } from "./bundled-workflow-fixture.ts";

const run = fixture("changes-dependencies-deliberately");

void test("a workspace lockfile may cover a member package, but a sibling lockfile cannot", async () => {
	await run({
		diff:
			patch("apps/invoices/package.json", '"sample": "2.0.0"') +
			patch("pnpm-lock.yaml", "  sample: 2.0.0") +
			patch("apps/cart/package-lock.json", "{}"),
		records: { "commits.json": { commits: [] } },
		reply(options) {
			const schema = z.object({
				manifests: z.array(
					z.object({
						path: z.string(),
						lockPaths: z.array(z.string()),
						entries: z.array(
							z.object({ name: z.string(), lockLines: z.array(z.object({ path: z.string() })) }),
						),
					}),
				),
			});
			assert.deepEqual(dataOf(options, schema).manifests, [
				{
					path: "apps/invoices/package.json",
					lockPaths: ["pnpm-lock.yaml"],
					entries: [{ name: "sample", lockLines: [{ path: "pnpm-lock.yaml" }] }],
				},
			]);
			return met;
		},
	});
});

void test("returns the scripted judgment and withholds it for a missing capture", async () => {
	for (const outcome of outcomes) {
		const { result } = await run({
			records: { "commits.json": { commits: [] } },
			reply: () => outcome,
		});
		assert.equal(result.outcome, outcome.outcome);
	}
	await assert.rejects(run({}), isNotRead);
});

void test("a changed declaration pairs both constraints with its own lockfile entry", async () => {
	const { result } = await run({
		diff:
			'diff --git a/package.json b/package.json\n@@ -1 +1 @@\n-"sample": "1.0.0"\n+"sample": "^1.0.0"\n' +
			patch("pnpm-lock.yaml", "  sample: 1.0.0", "  other: 2.0.0"),
		records: { "commits.json": { commits: [] } },
		reply(options) {
			const declaration = z.object({ value: z.string() });
			const shape = z.object({
				manifests: z.array(
					z.object({
						entries: z.array(
							z.object({
								name: z.string(),
								before: z.array(declaration),
								after: z.array(declaration),
								lockLines: z.array(z.object({ quote: z.string() })),
							}),
						),
					}),
				),
			});
			assert.deepEqual(dataOf(options, shape).manifests[0]?.entries, [
				{
					name: "sample",
					before: [{ value: "1.0.0" }],
					after: [{ value: "^1.0.0" }],
					lockLines: [{ quote: "  sample: 1.0.0" }],
				},
			]);
			return met;
		},
	});
	assert.equal(result.outcome, "MET");
});
