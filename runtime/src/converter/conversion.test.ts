import assert from "node:assert/strict";
import { readFileSync, readdirSync } from "node:fs";
import test from "node:test";
import { URL } from "node:url";
import { catalog, convert, packageDigest, select, shipped } from "./conversion.ts";

const resources = new URL(
	"../../../server/application/src/main/resources/workflows/",
	import.meta.url,
);
const keys = ["default", ...readdirSync(new URL("bundled/", resources))];
function original(key: string) {
	const path = key === "default" ? "default.ts" : `bundled/${key}/workflow.ts`;
	const files = { "workflow.ts": readFileSync(new URL(path, resources), "utf8") };
	return { workspace: "7", key, id: "91", version: 3, files, digest: packageDigest(files) };
}

await test("recognize each complete package by digest even if its key changes", () => {
	assert.equal(keys.length, 15);
	assert.deepEqual(
		[...shipped.keys()].toSorted(),
		[
			"changes-dependencies-deliberately",
			"defers-review-asks-into-tracked-work",
			"commits-are-atomic-and-cohesive",
			"links-the-change-to-its-issue",
			"plans-the-work-in-an-issue-first",
			"asks-answerable-questions",
			"closed-issue-outcome-recorded",
			"published-decisions-name-the-alternatives",
			"merges-only-after-approval",
			"merged-past-unresolved-review-threads",
			"ships-a-preview-with-each-new-view",
			"validates-and-escapes-untrusted-input",
			"default",
			"engaging-with-inline-review-comments",
			"commit-subjects-explain-each-change",
		].toSorted(),
	);
	assert.deepEqual([...catalog.keys()].toSorted(), keys.toSorted());
	for (const key of keys) {
		const source = { ...original(key), key: "my-copy" };
		assert.equal(catalog.get(key), source.digest);
		const snapshot = structuredClone(source);
		const next = convert(source);
		if (!shipped.has(key)) {
			assert.equal(next.state, "readOnly");
			assert.equal(next.reason, "NO_EQUIVALENT");
			continue;
		}
		assert.equal(next.state, "converted");
		assert.equal(next.original, source);
		assert.deepEqual(source, snapshot);
		assert.equal(next.workflow, key);
		assert.notEqual(next.digest, source.digest);
		assert.equal(next.digest, packageDigest(next.files));
		assert.deepEqual(convert(source), next);
	}
});

await test("do not run or discard a damaged, missing, oversized or customized package", () => {
	const source = original("default");
	for (const [files, reason] of [
		[null, "UNREADABLE"],
		[{}, "UNREADABLE"],
		[{ "workflow.ts": 3 }, "UNREADABLE"],
		[{ "workflow.ts": "ä".repeat(400_000) }, "TOO_LARGE"],
		[{ "workflow.ts": "a" }, "DIGEST_MISMATCH"],
	] as const) {
		const result = convert({ ...source, files });
		assert.equal(result.state, "readOnly");
		assert.equal(result.reason, reason);
		assert.equal(result.original.files, files);
	}
	for (const files of [
		{ ...source.files, "extra.ts": "export {}" },
		{ "workflow.ts": "throw new Error('do not run')" },
	]) {
		const result = convert({ ...source, files, digest: packageDigest(files) });
		assert.equal(result.state, "readOnly");
		assert.equal(result.reason, "NO_EQUIVALENT");
	}
});

await test("resolve active and draft independently and never fall back across workspaces or missing pins", () => {
	const live = original("engaging-with-inline-review-comments");
	const draft = {
		...original("commit-subjects-explain-each-change"),
		id: "92",
		key: live.key,
		version: 4,
	};
	const versions = [convert(live), convert(draft)] as const;
	const pins = [
		{ workspace: "7", state: "ACTIVE", workflow: "91" },
		{ workspace: "7", state: "DRAFT", workflow: "92" },
	] as const;
	const [head] = select("7", versions, pins);
	assert.deepEqual(head, { key: live.key, active: "91", draft: "92" });
	assert.throws(() => select("8", versions, pins));
	assert.throws(() => select("7", versions, [{ ...pins[0], workspace: "8" }]));
	assert.throws(() => select("7", versions, [{ ...pins[0], workflow: "95" }]));
	assert.throws(() => select("7", [...versions, versions[0]], pins));
	assert.deepEqual(select("7", versions, [...pins, { ...pins[0], workflow: "92" }]), [
		{ key: live.key, active: "CONFLICT", draft: "92" },
	]);
	assert.deepEqual(select("7", [convert({ ...live, files: null }), versions[1]], pins), [
		{ key: live.key, active: "READ_ONLY", draft: "92" },
	]);
});

await test("detect a changed file even when the pinned entry is intact", () => {
	const source = original("engaging-with-inline-review-comments");
	const files = { ...source.files, "workflows/child/workflow.ts": "export {}" };
	const changed = convert({ ...source, files });
	assert.equal(changed.state, "readOnly");
	assert.equal(changed.reason, "DIGEST_MISMATCH");
	const oversized = Object.fromEntries(Array.from({ length: 64 }, (_, i) => [`helper${i}.ts`, ""]));
	const excess = convert({ ...source, files: { ...source.files, ...oversized } });
	assert.equal(excess.state, "readOnly");
	assert.equal(excess.reason, "TOO_LARGE");
});

await test("implicit and saved defaults agree only for the same reviewed replacement", () => {
	const standard = convert(original("default"));
	const implicit = { workspace: "7", state: "ACTIVE", workflow: null } as const;
	const explicit = { ...implicit, workflow: standard.original.id };
	for (const pins of [
		[implicit, explicit],
		[explicit, implicit],
	]) {
		assert.deepEqual(select("7", [standard], pins), [
			{ key: "default", active: explicit.workflow },
		]);
		const other = convert({ ...original("engaging-with-inline-review-comments"), key: "default" });
		assert.deepEqual(select("7", [other], pins), [{ key: "default", active: "CONFLICT" }]);
	}
});
