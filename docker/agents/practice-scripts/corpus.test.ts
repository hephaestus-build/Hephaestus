/**
 * What each bundled package sends to a review, over the authored corpus. One snapshot per package, so
 * that a library change shows the packages it changes, and a change with no snapshot difference
 * sends the same input. Run with `--test-update-snapshots` to record a change on purpose.
 */
import assert from "node:assert/strict";
import { readdir } from "node:fs/promises";
import { availableParallelism } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { CASES } from "./corpus-cases.ts";
import { DIRECTION_CHARS } from "./lib/core/contract.ts";
import { packageSlugs as slugs, runBundledProgram, type BundledRun } from "./run-bundled.ts";

const SNAPSHOTS_DIR = path.join(import.meta.dirname, "corpus", "snapshots");

void test("a snapshot exists only for a package that exists", async () => {
	const snapshots = await readdir(SNAPSHOTS_DIR);
	assert.deepEqual(snapshots.toSorted(), slugs.map((slug) => `${slug}.snapshot`).toSorted());
});

const serialize = (value: unknown) => `${JSON.stringify(value, null, "\t")}\n`;

for (const slug of slugs) {
	void test(slug, async (t) => {
		const runs: Record<string, unknown> = {};
		const finished: BundledRun[] = [];
		while (finished.length < CASES.length) {
			// Each run is a process that mostly waits for its start.
			const batch = CASES.slice(finished.length, finished.length + availableParallelism());
			finished.push(
				...(await Promise.all(batch.map(async ({ run }) => runBundledProgram(slug, run)))),
			);
		}
		for (const [index, { reviews, outcome }] of finished.entries()) {
			const name = CASES[index]?.name ?? "";
			// The runtime cuts a longer direction with "…", and the model never reads its last instruction.
			for (const direction of reviews.flatMap((review) => review.directions ?? [])) {
				assert.ok(
					direction.length <= DIRECTION_CHARS && !direction.endsWith("…"),
					`${name}: a direction past ${String(DIRECTION_CHARS)} characters: ${direction}`,
				);
			}
			if (!("error" in outcome)) {
				runs[name] = reviews;
				continue;
			}
			const stopped =
				outcome.error instanceof Error ? outcome.error.message : String(outcome.error);
			// A package that refuses an item kind says nothing about that case.
			if (!stopped.includes("the workflow reads ")) {
				runs[name] = { stopped, reviews };
			}
		}
		t.assert.fileSnapshot(runs, path.join(SNAPSHOTS_DIR, `${slug}.snapshot`), {
			serializers: [serialize],
		});
	});
}
