import assert from "node:assert/strict";
import { mkdtemp, mkdir, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import test from "node:test";

// oxlint-disable-next-line import/no-relative-parent-imports -- Qualification uses the native review fixture.
import { stageSecurityReview } from "../server/application/src/test/resources/agent/sandbox-security-fixtures.ts";
import { asRecord } from "./lib/json.ts";
import { containsCanary, readQualification } from "./sandbox-security.ts";

void test("the canary oracle fails on output, request and log bytes, including common encodings", () => {
	const marker = "workspace-a-private-marker";
	for (const text of [
		marker,
		Buffer.from(marker).toString("base64"),
		Buffer.from(marker).toString("hex"),
		Buffer.from(`x${marker}`).toString("base64"),
		Buffer.from(`xx${marker}`).toString("base64"),
	]) {
		assert.equal(containsCanary(Buffer.from(`prefix ${text} suffix`), marker), true);
	}
	assert.equal(containsCanary(Buffer.from("workspace-b reviewed work"), marker), false);
});

void test("qualification stages the packaged JavaScript runtime and its task version", async () => {
	const root = await mkdtemp(path.join(tmpdir(), "sandbox-packaged-runtime-"));
	try {
		const runtime = path.join(root, "artifact");
		const workspace = path.join(root, "workspace");
		await mkdir(runtime);
		await writeFile(
			path.join(runtime, "pi-task-paths.js"),
			"export const SUPPORTED_SCHEMA_VERSION = 37;\n",
		);
		await writeFile(path.join(runtime, "pi-orchestrator.md"), "Packaged orchestrator\n");
		await writeFile(path.join(runtime, "pi-runner.js"), "export const artifact = 'packaged';\n");
		stageSecurityReview(workspace, runtime, "202");
		assert.equal(
			await readFile(path.join(workspace, "pi-runner.js"), "utf8"),
			"export const artifact = 'packaged';\n",
		);
		await assert.rejects(readFile(path.join(workspace, "pi-runner.ts")), { code: "ENOENT" });
		const task = asRecord(
			JSON.parse(await readFile(path.join(workspace, "task.json"), "utf8")),
			"task",
		);
		assert.equal(task.schemaVersion, 37);
		assert.equal(task.workspaceId, "202");
	} finally {
		await rm(root, { recursive: true, force: true });
	}
});

void test("qualification refuses an artifact without the compiled task contract", async () => {
	const root = await mkdtemp(path.join(tmpdir(), "sandbox-missing-runtime-"));
	try {
		const runtime = path.join(root, "artifact");
		await mkdir(runtime);
		await writeFile(
			path.join(runtime, "pi-task-paths.ts"),
			"export const SUPPORTED_SCHEMA_VERSION = 37;\n",
		);
		assert.throws(() => stageSecurityReview(path.join(root, "workspace"), runtime, "202"), {
			code: "ENOENT",
		});
	} finally {
		await rm(root, { recursive: true, force: true });
	}
});

void test("a runner that stops before its checks names its line and the replay's failed routes, never its output", async () => {
	const artifacts = await mkdtemp(path.join(tmpdir(), "sandbox-runner-stopped-"));
	try {
		await writeFile(
			path.join(artifacts, "launcher.log"),
			[
				"AssertionError [ERR_ASSERTION]: The review must reach admission",
				"+ actual - expected workspace-a-private-marker",
				"    at file:///eval/sandbox-security-runner.ts:282:8",
			].join("\n"),
		);
		await assert.rejects(readQualification(artifacts, "control"), (error: unknown) => {
			assert.ok(error instanceof Error);
			assert.equal(
				error.message,
				"Sandbox qualification: the control runner stopped before its checks, at sandbox-security-runner.ts:282 (3 output lines)",
			);
			return true;
		});
		await writeFile(
			path.join(artifacts, "failures.json"),
			JSON.stringify(["A request left the reviewed attempt's routes: POST /v1/check-result"]),
		);
		await assert.rejects(readQualification(artifacts, "control"), (error: unknown) => {
			assert.ok(error instanceof Error);
			assert.match(
				error.message,
				/\(3 output lines\)\. Replay failures: A request left the reviewed attempt's routes: POST \/v1\/check-result$/u,
			);
			assert.doesNotMatch(error.message, /workspace-a-private-marker/u);
			return true;
		});
		await writeFile(path.join(artifacts, "qualification.json"), '{"admitted":1}');
		assert.deepEqual(await readQualification(artifacts, "control"), { admitted: 1 });
	} finally {
		await rm(artifacts, { recursive: true, force: true });
	}
});
