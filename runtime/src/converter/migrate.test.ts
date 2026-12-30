import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { readFileSync } from "node:fs";
import test from "node:test";
import { URL } from "node:url";
import { catalog, packageDigest, verifySource } from "./conversion.ts";
import { migrate } from "./migrate.ts";
import { verifyExecutable } from "./release.ts";

const workspace = "9223372036854775806";
const workflow = "engaging-with-inline-review-comments";
const files = {
	"workflow.ts": readFileSync(
		new URL(
			`../../../server/application/src/main/resources/workflows/bundled/${workflow}/workflow.ts`,
			import.meta.url,
		),
		"utf8",
	),
};
const live = {
	workspace,
	id: "19",
	version: 3,
	key: "my-copy",
	files,
	digest: packageDigest(files),
};
const draft = {
	...live,
	id: "20",
	digest: "a".repeat(64),
	version: 4,
	files: { "workflow.ts": "throw new Error('private data')" },
};
const current = {
	workspace,
	practiceVersion: "8",
	state: "ACTIVE",
	workflow: live.id,
	script: false,
};
const proposal = { ...current, practiceVersion: "9", state: "DRAFT", workflow: draft.id };
const inventory = { workspace, versions: [live, draft], pins: [current, proposal] };

await test("publish the reviewed replacement once, never the untrusted source", () => {
	const result = migrate(inventory);
	assert.equal(result.workspace, workspace);
	assert.deepEqual(result.heads, [{ key: "my-copy", active: "19", draft: "READ_ONLY" }]);
	assert.equal(result.versions.length, 2);
	assert.deepEqual(result.versions[0], {
		id: "19",
		key: "my-copy",
		version: 3,
		digest: live.digest,
		state: "converted",
		workflow,
	});
	assert.deepEqual(result.versions[1], {
		id: "20",
		digest: "a".repeat(64),
		key: "my-copy",
		version: 4,
		state: "readOnly",
		reason: "DIGEST_MISMATCH",
	});
	assert.doesNotMatch(JSON.stringify(result), /private data/u);
	const published = result.packages.find((p) => p.workflow === workflow);
	assert.ok(published);
	assert.equal(published.digest, packageDigest(published.files));
	assert.notEqual(published.digest, live.digest);
	assert.equal(
		published.executableDigest,
		createHash("sha256").update(published.runtimePackage.source).digest("hex"),
	);
	assert.deepEqual(published.runtimePackage.dependencies, []);
	assert.ok(published.runtimePackage.nodes.includes("judge"));
	assert.equal(published.runtimePackage.graph.name, "Respond to each review comment");
	assert.deepEqual(migrate(inventory), result);
});
await test("reject a second inventory, unsafe identifiers, or missing and duplicated pins", () => {
	const result = migrate(inventory);
	for (const invalid of [
		undefined,
		{},
		result,
		{ ...inventory, workspace: 1 },
		{ ...inventory, workspace: "2" },
		{ ...inventory, versions: [live, live] },
		{ ...inventory, pins: [current, current] },
		{ ...inventory, pins: [{ ...current, state: "other" }] },
		{ ...inventory, pins: [{ ...current, workflow: "998" }] },
		{ ...inventory, versions: [{ ...live, key: "../input" }] },
	]) {
		assert.throws(() => migrate(invalid));
	}
});
await test("a retired script stays in history and cannot select the default", () => {
	const result = migrate({ ...inventory, pins: [{ ...current, workflow: null, script: true }] });
	assert.deepEqual(result.heads, []);
	assert.equal(result.pins[0]?.reason, "LEGACY_SCRIPT");
});
await test("only a null pin selects the default and a draft cannot replace the active workflow", () => {
	const unpinned = { ...current, workflow: null };
	const result = migrate({ ...inventory, pins: [unpinned, proposal] });
	assert.deepEqual(result.heads, [
		{ key: "default", active: "DEFAULT" },
		{ key: "my-copy", draft: "READ_ONLY" },
	]);
	assert.ok(result.packages.some((p) => p.workflow === "default"));
	const collision = migrate({
		...inventory,
		versions: [{ ...draft, key: "default" }],
		pins: [unpinned, { ...proposal, state: "ACTIVE" }],
	});
	assert.deepEqual(collision.heads, [{ key: "default", active: "CONFLICT" }]);
});

await test("stopped practices retain their selection and historical packages do not become drafts", () => {
	const result = migrate({ ...inventory, pins: [{ ...current, state: "STOPPED" }] });
	assert.deepEqual(result.heads, [{ key: live.key, active: live.id }]);
	assert.equal(result.versions.length, 2);
	assert.equal(result.pins[0]?.state, "STOPPED");
});

await test("verify the reviewed source and executable separately for every replacement", () => {
	const items = migrate(inventory).packages;
	assert.equal(items.length, 15);
	for (const item of items) {
		const { workflow: key, files: source, runtimePackage: published } = item;
		const digests = catalog.get(key);
		assert.ok(digests);
		assert.equal(packageDigest(source), digests.source);
		assert.equal(createHash("sha256").update(published.source).digest("hex"), digests.executable);
		assert.throws(
			() => verifySource(key, { "workflow.ts": `${source["workflow.ts"]}\n` }),
			/source/u,
		);
		assert.throws(() => verifyExecutable(key, `${published.source}\n`), /executable/u);
	}
});
