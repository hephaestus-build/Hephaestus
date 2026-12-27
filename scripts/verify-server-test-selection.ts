import assert from "node:assert/strict";
import { glob, readFile, rm } from "node:fs/promises";
import path from "node:path";

import { XMLParser } from "fast-xml-parser";
import { SyntaxValidator } from "fast-xml-validator";

import { committedDatabaseShards, committedShards } from "./lib/integration-durations.ts";
import { isRecord } from "./lib/json.ts";
import { run } from "./lib/process.ts";

/** A Java test source, by its path below the source root. */
interface TestSource {
	path: string;
	text: string;
}

/**
 * The qualified names of the classes that declare `@ParameterizedClass`, by simple name. A dry run does not
 * expand such a class: its report has one entry for the whole class, without a skipped mark.
 */
export function parameterizedClasses(sources: readonly TestSource[]): Map<string, string[]> {
	const classes = new Map<string, string[]>();
	for (const source of sources) {
		const outer = source.path.replace(/\.java$/u, "").replaceAll("/", ".");
		for (const { groups } of source.text.matchAll(
			/^[\t ]*(?:@.*)?@ParameterizedClass\b[\s\S]*?\b(?:class|record)\s+(?<name>\w+)/gmu,
		)) {
			const name = groups?.name;
			assert.ok(name !== undefined);
			const qualified = outer.split(".").at(-1) === name ? outer : `${outer}$${name}`;
			classes.set(name, [...(classes.get(name) ?? []), qualified]);
		}
	}
	return classes;
}

/** The parameterized class that an entry without a skipped mark stands for. */
function unexpandedClass(
	className: string,
	name: string,
	parameterized: ReadonlyMap<string, readonly string[]>,
): string {
	// The report names the Gradle task, and not the package, for a top-level class. It names the
	// enclosing class for a nested one.
	const topLevel = className.startsWith("Gradle Test Run :");
	const candidates = (parameterized.get(name) ?? []).filter((candidate) =>
		topLevel ? !candidate.includes("$") : candidate === `${className}$${name}`,
	);
	const [only] = candidates;
	assert.ok(
		only !== undefined,
		`An inventory contains an executed test: ${className}#${name}. The inventory finds a @ParameterizedClass by its class name, so such a class declares the annotation itself and takes no @DisplayName`,
	);
	assert.equal(
		candidates.length,
		1,
		`The report does not tell these classes apart. Rename one: ${candidates.join(", ")}`,
	);
	return only;
}

export function testIdentities(
	xml: string,
	parameterized: ReadonlyMap<string, readonly string[]> = new Map(),
): Set<string> {
	assert.equal(SyntaxValidator.validate(xml), true, "Invalid JUnit XML");
	const parsed: unknown = new XMLParser({ ignoreAttributes: false }).parse(xml);
	assert.ok(isRecord(parsed) && isRecord(parsed.testsuite), "Expected a JUnit testsuite");
	const cases: unknown = parsed.testsuite.testcase;
	if (cases === undefined) {
		return new Set();
	}
	const tests: unknown[] = Array.isArray(cases) ? cases : [cases];
	const unexpanded = new Set<string>();
	return new Set(
		tests.map((entry) => {
			assert.ok(isRecord(entry), "Invalid JUnit testcase");
			const className = entry["@_classname"];
			const name = entry["@_name"];
			assert.ok(typeof className === "string");
			assert.ok(typeof name === "string");
			if (Object.hasOwn(entry, "skipped")) {
				return `${className}#${name}`;
			}
			assert.ok(
				!Object.hasOwn(entry, "failure") && !Object.hasOwn(entry, "error"),
				`An inventory contains a failed test: ${className}#${name}`,
			);
			const identity = unexpandedClass(className, name, parameterized);
			// The report has one entry for each class. A second one is another class: it inherits the
			// annotation, so no source declares it, and it has the same simple name or @DisplayName.
			assert.ok(
				!unexpanded.has(identity),
				`The inventory reports two parameterized classes as ${className}#${name}. Rename the one that is not ${identity}, and declare @ParameterizedClass on it`,
			);
			unexpanded.add(identity);
			return identity;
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

const topLevelClasses = (tests: Set<string>) =>
	new Set([...tests].map((id) => id.split(/[#$]/u, 1)[0] ?? id));

/** Each test of a split tier belongs to exactly one part, and so does each class with all its tests. */
export function assertParts(tier: Set<string>, parts: Set<string>[]): void {
	assertCoverage(tier, parts, true);
	// Different methods of one class must not run in different JVMs.
	assertCoverage(topLevelClasses(tier), parts.map(topLevelClasses), true);
}

export function assertIntegrationParts(integration: Set<string>, parts: Set<string>[]): void {
	assertParts(integration, parts);
	const [first, second] = parts;
	assert.ok(first && second, "Missing a review part");
	assertArchitectureInReview(integration, first.union(second));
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

async function declaredParameterizedClasses(sourceRoot: string): Promise<Map<string, string[]>> {
	const sources: TestSource[] = [];
	for await (const file of glob("**/*.java", { cwd: sourceRoot })) {
		sources.push({ path: file, text: await readFile(path.resolve(sourceRoot, file), "utf8") });
	}
	return parameterizedClasses(sources);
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
		"Review",
		...Array.from({ length: shards }, (_, index) => `Shard${index + 1}`),
	].flatMap((shard) => [1, 2].map((part) => `integration${shard}Part${part}Inventory`));
	const databaseInventories = Array.from(
		{ length: committedDatabaseShards() },
		(_, index) => `databaseShard${index + 1}Inventory`,
	);
	// Dry-run reports are isolated from execution and coverage reports.
	await rm(reports, { recursive: true, force: true });
	await run(
		process.execPath,
		[
			wrapper,
			":application:testInventory",
			...tierInventories.map((inventory) => `:application:${inventory}`),
			...[...shardInventories, ...databaseInventories].map(
				(inventory) => `:application:${inventory}`,
			),
			// CI names the architecture tier here, so one Gradle start serves both.
			...process.argv.slice(2),
		],
		{
			cwd: server,
		},
	);
	const parameterized = await declaredParameterizedClasses(
		path.resolve(server, "application/src/test/java"),
	);
	const readIdentities = async (inventory: string): Promise<Set<string>> => {
		const identities = new Set<string>();
		for await (const file of glob(path.resolve(reports, inventory, "xml/TEST-*.xml"))) {
			for (const identity of testIdentities(await readFile(file, "utf8"), parameterized)) {
				identities.add(identity);
			}
		}
		return identities;
	};
	const all = await readIdentities("testInventory");
	const tierTests = await Promise.all(tierInventories.map(readIdentities));
	assertCoverage(all, tierTests, false);
	const integration = await readIdentities("integrationInventory");
	const groups = await Promise.all(shardInventories.map(readIdentities));
	assertIntegrationParts(integration, groups);
	const database = await readIdentities("databaseInventory");
	assertParts(database, await Promise.all(databaseInventories.map(readIdentities)));
	console.log(
		`JUnit discovery: ${all.size} non-live discovery entries covered; ${integration.size} integration entries partitioned exactly once into review and ${shards} shards; ${database.size} database entries partitioned exactly once into ${databaseInventories.length} jobs.`,
	);
}

if (import.meta.main) {
	await main();
}
