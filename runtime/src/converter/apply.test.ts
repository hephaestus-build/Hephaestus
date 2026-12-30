import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import { URL } from "node:url";
import { Client } from "pg";

import { apply, heads, selection, successors } from "./apply.ts";
import { packageDigest } from "./conversion.ts";
import { migrate } from "./migrate.ts";

const workspace = "4";
const key = "explain-commits";
const files = {
	"workflow.ts": readFileSync(
		new URL(
			"../../../server/application/src/main/resources/workflows/bundled/commit-subjects-explain-each-change/workflow.ts",
			import.meta.url,
		),
		"utf8",
	),
};
const live = { workspace, key, id: "13", version: 2, files, digest: packageDigest(files) };
const changed = {
	...live,
	id: "14",
	version: 7,
	files: { "workflow.ts": "custom" },
	digest: "a".repeat(64),
};
const pin = { workspace, practiceVersion: "8", state: "ACTIVE", workflow: live.id, script: false };
const report = migrate({
	workspace,
	versions: [live, changed],
	pins: [pin, { ...pin, practiceVersion: "9", state: "DRAFT", workflow: changed.id }],
});

await test("stop before reading the catalog when a start holds the migration lock", async (t) => {
	const client = new Client();
	const calls: string[] = [];
	t.mock.method(client, "query", async (sql: string) => {
		calls.push(sql);
		if (
			sql.includes("pg_try_advisory_lock(hashtext('hephaestus'), hashtext('database-migration'))")
		) {
			return { rows: [{ locked: false }] };
		}
		assert.fail("The writer continued without the migration lock.");
	});
	await assert.rejects(apply(client, "a".repeat(64)), /migration lock/u);
	assert.equal(calls.length, 1);
});

await test("keep the refusal for each original even without a current practice", () => {
	const orphan = { ...changed, key: "orphan", id: "15", digest: packageDigest(changed.files) };
	const result = migrate({
		workspace,
		versions: [live, changed, orphan],
		pins: [pin],
	});
	assert.deepEqual(heads(result), [
		{ key, active: live.id, refusals: { "14": "DIGEST_MISMATCH" } },
		{ key: "orphan", refusals: { "15": "NO_EQUIVALENT" } },
	]);
});

await test("preserve the original key, advance past unpublished versions and keep the original ID", () => {
	const [row] = successors(report);
	assert.ok(row);
	assert.equal(row.key, key);
	assert.equal(row.version, 8);
	assert.equal(row.original, live.id);
	assert.equal(row.pkg.workflow, "commit-subjects-explain-each-change");
	assert.equal(successors(report).length, 1);
	assert.throws(() => successors({ ...report, packages: [] }));
});

await test("reject an exhausted version number or a duplicate successor digest during inspection", () => {
	const [row] = successors(report);
	assert.ok(row);
	for (const change of [{ version: 2_147_483_647 }, { digest: row.pkg.digest }]) {
		const versions = report.versions.map((item) =>
			item.id === changed.id ? { ...item, ...change } : item,
		);
		assert.throws(() => successors({ ...report, versions }), /allocate/u);
	}
});

await test("resolve the draft independently and refuse the wrong key or an unknown successor", () => {
	const replacements = new Map([[live.id, { key, id: "9007199254740993" }]]);
	const [head] = report.heads;
	assert.ok(head);
	assert.deepEqual(selection(head.key, head.active, replacements), {
		id: "9007199254740993",
		reason: null,
	});
	assert.deepEqual(selection(head.key, head.draft, replacements), {
		id: null,
		reason: "READ_ONLY",
	});
	assert.deepEqual(selection(head.key, "CONFLICT", replacements), { id: null, reason: "CONFLICT" });
	assert.deepEqual(selection(head.key, undefined, replacements), { id: null, reason: null });
	assert.throws(() => selection("other", head.active, replacements));
	assert.throws(() => selection(key, "999", replacements));
});

await test("resolve an implicit default to the same successor as its matching saved copy", () => {
	const source = {
		"workflow.ts": readFileSync(
			new URL(
				"../../../server/application/src/main/resources/workflows/default.ts",
				import.meta.url,
			),
			"utf8",
		),
	};
	const old = { ...live, key: "default", files: source, digest: packageDigest(source) };
	const inventory = migrate({ workspace, versions: [old], pins: [{ ...pin, workflow: null }] });
	const rows = successors(inventory);
	assert.equal(rows.length, 1);
	assert.equal(rows[0]?.original, old.id);
	assert.equal(rows[0].standard, true);
});
