import assert from "node:assert/strict";
import { globSync, readFileSync } from "node:fs";
import { test } from "node:test";

import { revision, snapshot } from "./vertical-trees.ts";
import { repositoryPath } from "./verticals/paths.ts";
import { application, plan } from "./verticals/plan.ts";
import { migration, migrationPath } from "./verticals/publication-migration.ts";

// These tests read the tree that is checked out, so they cover the changelog that the move wrote,
// not a fixture. `vertical-publications.test.ts` covers the generator against fixtures.
const changelogs = `${application}src/main/resources/db/changelog/next/*-move-pilot.xml`;

await test("the committed pilot changelog is the one that a replay of the move generates", () => {
	const [committed, ...extra] = globSync(changelogs);
	assert.ok(committed !== undefined && extra.length === 0, "expected one pilot changelog");
	const xml = readFileSync(committed, "utf8");
	const [forward = ""] = xml.split("<rollback>");
	const pairs = new Map(
		[...forward.matchAll(/\('(?<from>[^']+)', '(?<to>[^']+)'\)/gu)].map(
			(match) => [match.groups?.from ?? "", match.groups?.to ?? ""] as const,
		),
	);
	const fixed = new Set(
		[...forward.matchAll(/NOT IN \((?<ids>[^)]*)\)/gu)].flatMap((match) =>
			[...(match.groups?.ids ?? "").matchAll(/'(?<id>[^']+)'/gu)].map((id) => id.groups?.id ?? ""),
		),
	);
	assert.ok(pairs.size > 0, "no renamed class in the changelog");

	const replayed = migration("pilot", pairs, fixed);
	assert.ok(replayed !== undefined);
	assert.equal(xml, replayed.xml);
	const renamed = repositoryPath(committed);
	for (const native of [renamed, renamed.replaceAll("/", "\\")]) {
		assert.equal(migrationPath(replayed.file, [native]), renamed, native);
	}
	assert.equal(
		migration("pilot", new Map([...pairs].toReversed()), fixed)?.xml,
		xml,
		"the order of the pairs must not matter",
	);
});

await test("the pilot move leaves no file for a second pilot run", () => {
	assert.equal(plan("pilot", snapshot(revision("HEAD"))).paths.size, 0);
});
