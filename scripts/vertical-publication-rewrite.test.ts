import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";

import { application, root } from "./verticals/paths.ts";
import { migration } from "./verticals/publication-migration.ts";

void test("the PostgreSQL fixture runs the exact generated publication migration", () => {
	const source = `${root}.original`;
	const pairs = new Map(
		["Batch$Requested", "Handler"].map((type) => [`${source}.${type}`, `${root}.moved.${type}`]),
	);
	const fixed = new Set([`${source}.Handler.fixed`]);
	const change = migration("all", pairs, fixed);
	assert.ok(change);
	const file = `${application}src/test/resources/db/publication-rewrite.xml`;
	assert.equal(readFileSync(file, "utf8"), change.xml);
});
