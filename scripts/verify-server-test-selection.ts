import assert from "node:assert/strict";
import { glob, readFile, rm } from "node:fs/promises";
import path from "node:path";

import { XMLParser } from "fast-xml-parser";
import { SyntaxValidator } from "fast-xml-validator";

import { committedShards } from "./lib/integration-durations.ts";
import { isRecord } from "./lib/json.ts";
import { run } from "./lib/process.ts";

export function testIdentities(xml: string): Set<string> {
	assert.equal(SyntaxValidator.validate(xml), true, "Invalid JUnit XML");
	const parsed: unknown = new XMLParser({ ignoreAttributes: false }).parse(xml);
	assert.ok(isRecord(parsed) && isRecord(parsed.testsuite), "Expected a JUnit testsuite");
	const cases: unknown = parsed.testsuite.testcase;
	if (cases === undefined) {
		return new Set();
	}
	const tests: unknown[] = Array.isArray(cases) ? cases : [cases];
	return new Set(
		tests.map((entry) => {
			assert.ok(isRecord(entry), "Invalid JUnit testcase");
			assert.ok(Object.hasOwn(entry, "skipped"), "An inventory contains an executed test");
			const className = entry["@_classname"];
			const name = entry["@_name"];
			assert.ok(typeof className === "string");
			assert.ok(typeof name === "string");
			return `${className}#${name}`;
		}),
	);
}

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
		(id) => id.startsWith("de.tum.cit.aet.hephaestus.architecture.") && !review.has(id),
	);
	assert.deepEqual(
		missing,
		[],
		`Restore the architecture package in reviewShardTests in server/application/build.gradle.kts so draft PRs run these checks (docs/contributor/ci-cd.mdx, Integration shards): ${missing.join(", ")}`,
	);
}

async function readIdentities(directory: string): Promise<Set<string>> {
	const identities = new Set<string>();
	for await (const file of glob(`${directory}/TEST-*.xml`)) {
		for (const identity of testIdentities(await readFile(file, "utf8"))) {
			identities.add(identity);
		}
	}
	return identities;
}

async function main(): Promise<void> {
	const root = path.resolve(import.meta.dirname, "..");
	const server = path.resolve(root, "server");
	const reports = path.resolve(server, "application/build/test-selection");
	const wrapper = path.resolve(import.meta.dirname, "run-gradlew.ts");
	const tierInventories = [
		"unitInventory",
		"architectureInventory",
		"integrationInventory",
		"databaseInventory",
	];
	const shards = committedShards();
	const shardInventories = [
		"integrationReviewInventory",
		...Array.from({ length: shards }, (_, index) => `integrationShard${index + 1}Inventory`),
	];
	// Dry-run reports are isolated from execution and coverage reports.
	await rm(reports, { recursive: true, force: true });
	await run(
		process.execPath,
		[
			wrapper,
			":application:testInventory",
			...tierInventories.map((inventory) => `:application:${inventory}`),
			...shardInventories.map((inventory) => `:application:${inventory}`),
		],
		{
			cwd: server,
		},
	);
	const all = await readIdentities(path.resolve(reports, "testInventory", "xml"));
	const tierTests = await Promise.all(
		tierInventories.map(async (inventory) =>
			readIdentities(path.resolve(reports, inventory, "xml")),
		),
	);
	assertCoverage(all, tierTests, false);
	const integration = await readIdentities(path.resolve(reports, "integrationInventory", "xml"));
	const groups = await Promise.all(
		shardInventories.map(async (inventory) =>
			readIdentities(path.resolve(reports, inventory, "xml")),
		),
	);
	assertCoverage(integration, groups, true);
	const [review] = groups;
	assert.ok(review);
	assertArchitectureInReview(integration, review);
	console.log(
		`JUnit discovery: ${all.size} non-live discovery entries covered; ${integration.size} integration entries partitioned exactly once into review and ${shards} shards.`,
	);
}

if (import.meta.main) {
	await main();
}
