import assert from "node:assert/strict";
import { test } from "node:test";
import { z } from "zod";

import { dataOf, fixture, met } from "./bundled-workflow-fixture.ts";

const run = fixture("changes-dependencies-deliberately");

void test("a workspace lockfile may cover a member package, but a sibling lockfile cannot", async () => {
	await run({
		diff: null,
		parts: [
			{
				title: "Dependency files",
				paths: [
					"apps/invoices/package.json",
					"apps/invoices/package.json",
					"pnpm-lock.yaml",
					"apps/cart/package-lock.json",
				],
				sources: ["scm.pull-request.diff"],
				characters: 80,
			},
		],
		records: { "commits.json": { commits: [] } },
		reply(options) {
			const schema = z.object({
				manifests: z.array(
					z.object({
						path: z.string(),
						lockPaths: z.array(z.string()),
					}),
				),
			});
			assert.deepEqual(dataOf(options, schema).manifests, [
				{
					path: "apps/invoices/package.json",
					lockPaths: ["pnpm-lock.yaml"],
				},
			]);
			return met;
		},
	});
});
