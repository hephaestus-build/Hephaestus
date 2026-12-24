import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";

import {
	resolveTaskPaths,
	SUPPORTED_SCHEMA_VERSION,
	taskPaths,
} from "../../../main/resources/agent/pi-task-paths.ts";

const paths = {
	contextRoot: "areas/scm",
	repositoryRoot: "repos/project",
	manifest: "manifest.json",
	practiceIndex: "practices/index.json",
	preparedFeedback: "history/prepared.json",
	practiceScripts: "scripts/practices",
};

void test("resolves a completely relocated layout without any captured-input prefix", () => {
	assert.deepEqual(taskPaths(paths), paths);
	const resolved = resolveTaskPaths("/workspace", paths);
	for (const [key, value] of Object.entries(paths)) {
		assert.equal(Reflect.get(resolved, key), `/workspace/${value}`);
	}
});

for (const invalid of [undefined, null, [], "paths", {}]) {
	void test(`rejects a missing or invalid path map: ${JSON.stringify(invalid)}`, () => {
		assert.throws(() => taskPaths(invalid), /task.json/u);
	});
}
for (const invalid of [
	"",
	" ",
	"\u00A0",
	"\u2007",
	"\u202F",
	"/etc/passwd",
	"../secret",
	"area/../secret",
	"area/./file",
	"area//file",
	"area/",
	"C:/secret",
	String.raw`area\file`,
	"area\u0000file",
	"area\nfile",
	"area\u0085file",
]) {
	void test(`rejects non-normalized or unsafe task paths: ${JSON.stringify(invalid)}`, () => {
		for (const key of Object.keys(paths)) {
			assert.throws(
				() => taskPaths({ ...paths, [key]: invalid }),
				/normalized workspace-relative path/u,
			);
		}
	});
}
void test("ignores additive metadata without relaxing required path validation", () => {
	assert.deepEqual(taskPaths({ ...paths, interactiveFrames: { url: "/frames" } }), paths);
	assert.throws(() => taskPaths({ ...paths, manifest: 42 }), /manifest/u);
});

void test("accepts the envelope produced by the Java task writer, at the version the runner supports", () => {
	assert.equal(SUPPORTED_SCHEMA_VERSION, 8);
	const envelope: unknown = JSON.parse(
		readFileSync(new URL("../task-fixtures/practice-review.json", import.meta.url), "utf8"),
	);
	assert.ok(typeof envelope === "object" && envelope !== null);
	assert.equal(taskPaths(envelope).contextRoot, Reflect.get(envelope, "contextRoot"));
	assert.equal(taskPaths(envelope).practiceScripts, "work/practice-scripts/practices");
	assert.equal(Reflect.get(envelope, "schemaVersion"), SUPPORTED_SCHEMA_VERSION);
	assert.equal(Reflect.has(envelope, "kind"), false);
	assert.equal(Reflect.has(envelope, "task"), false);
	assert.equal(Reflect.has(envelope, "paths"), false);
});

const valid = {
	schemaVersion: SUPPORTED_SCHEMA_VERSION,
	reviewId: "11111111-1111-4111-8111-111111111111",
	jobId: "22222222-2222-4222-8222-222222222222",
	attempt: 1,
	workspaceId: "1",
	...paths,
	prompt: "Review",
};

/** Boots the full runner on `envelope` and returns how it ended. */
function runWith(envelope: unknown) {
	const root = mkdtempSync(path.join(tmpdir(), "invalid-task-"));
	try {
		writeFileSync(path.join(root, "task.json"), JSON.stringify(envelope));
		const child = spawnSync(
			process.execPath,
			[fileURLToPath(new URL("../../../main/resources/agent/pi-runner.ts", import.meta.url))],
			{
				env: { ...process.env, PI_RUNNER_CWD: root },
				encoding: "utf8",
				// Boot the full runner and its SDK; this asserts the exit contract, not startup speed.
				timeout: 30_000,
			},
		);
		assert.equal(child.error, undefined, "The runner must finish before its exit is checked");
		return child;
	} finally {
		rmSync(root, { recursive: true, force: true });
	}
}

for (const [name, envelope] of Object.entries({
	"missing paths": {
		schemaVersion: SUPPORTED_SCHEMA_VERSION,
		reviewId: "11111111-1111-4111-8111-111111111111",
		jobId: "22222222-2222-4222-8222-222222222222",
		attempt: 1,
		workspaceId: "1",
		prompt: "Review",
	},
	traversal: { ...valid, manifest: "../secret" },
})) {
	void test(`runner exits with contract drift before execution for ${name}`, () => {
		const { status, stderr } = runWith(envelope);
		assert.equal(status, 42, stderr);
	});
}

// During an update a server can meet the image of the version before or after its own.
for (const [name, schemaVersion] of Object.entries({
	"the version before": SUPPORTED_SCHEMA_VERSION - 1,
	"the version after": SUPPORTED_SCHEMA_VERSION + 1,
})) {
	void test(`a server of ${name} stops the runner, which names the reason`, () => {
		const { status, stderr } = runWith({ ...valid, schemaVersion });
		assert.equal(status, 42, stderr);
		assert.match(stderr, /task\.invalid/u);
		assert.match(stderr, /schema_version/u);
	});
}
