import assert from "node:assert/strict";
import { rm } from "node:fs/promises";
import path from "node:path";

import { committedShards } from "./lib/integration-durations.ts";
import { asRecord, readJsonFile } from "./lib/json.ts";
import { run } from "./lib/process.ts";

export function assertCoverage(
	expected: Set<string>,
	groups: Set<string>[],
	disjoint: boolean,
): void {
	assert.ok(expected.size > 0, "Discovery returned no tests");
	assert.ok(
		groups.every((group) => group.size > 0),
		"A required tier or shard contains no tests",
	);
	const actual = new Set(groups.flatMap((group) => [...group]));
	assert.deepEqual(
		[...expected.difference(actual)].toSorted(),
		[],
		"Tests omitted by every tier or shard",
	);
	assert.deepEqual(
		[...actual.difference(expected)].toSorted(),
		[],
		"Selected tests outside the inventory",
	);
	if (disjoint) {
		assert.equal(
			groups.reduce((count, group) => count + group.size, 0),
			actual.size,
			"Shards overlap",
		);
	}
}

export function assertArchitectureInReview(integration: Set<string>, review: Set<string>): void {
	const missing = [...integration].filter(
		(id) => id.includes(":de.tum.cit.aet.hephaestus.architecture.") && !review.has(id),
	);
	assert.deepEqual(
		missing,
		[],
		`Restore the architecture package in reviewShardTests in server/application/build.gradle.kts so draft PRs run these checks (docs/contributor/ci-cd.mdx, Integration shards): ${missing.join(", ")}`,
	);
}

/** The tests of each selection, by the name of the Gradle task that selects them. */
export function selectedTests(report: unknown): Map<string, Set<string>> {
	return new Map(
		Object.entries(asRecord(report, "The test selections")).map(([task, tests]) => {
			assert.ok(
				Array.isArray(tests) && tests.every((id) => typeof id === "string"),
				`${task} has no list of tests`,
			);
			const ids = new Set<string>(tests);
			assert.equal(ids.size, tests.length, `${task} lists a test twice`);
			return [task, ids];
		}),
	);
}

async function main(): Promise<void> {
	const server = path.resolve(import.meta.dirname, "../server");
	const report = path.resolve(server, "application/build/test-selection/tests.json");
	// An older report must not stand in for this run's.
	await rm(path.dirname(report), { recursive: true, force: true });
	await run(
		process.execPath,
		[
			path.resolve(import.meta.dirname, "run-gradlew.ts"),
			// CI names the architecture tier here. One Gradle start serves both, and the tier, which
			// takes longer, starts first.
			...process.argv.slice(2),
			":application:testSelections",
		],
		{ cwd: server },
	);
	const selections = selectedTests(await readJsonFile(report));
	const take = (task: string): Set<string> => {
		const tests = selections.get(task);
		assert.ok(tests, `The report has no selection of ${task}`);
		selections.delete(task);
		return tests;
	};
	const all = take("testInventory");
	const integration = take("integrationTest");
	const review = take("integrationReviewInventory");
	const shards = Array.from({ length: committedShards() }, (_, index) =>
		take(`integrationShard${index + 1}Inventory`),
	);
	// What is left are the other tiers.
	assertCoverage(all, [integration, ...selections.values()], false);
	assertCoverage(integration, [review, ...shards], true);
	assertArchitectureInReview(integration, review);
	console.log(
		`JUnit discovery: ${all.size} non-live tests are in a tier; ${integration.size} integration tests are in the review shard or exactly one of ${shards.length} numbered shards.`,
	);
}

if (import.meta.main) {
	await main();
}
