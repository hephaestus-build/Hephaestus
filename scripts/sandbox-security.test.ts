import assert from "node:assert/strict";
import { mkdtemp, mkdir, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import test from "node:test";

// oxlint-disable-next-line import/no-relative-parent-imports -- Qualification checks the runtime's input contract.
import { reviewInputSchema } from "../docker/agents/practice-scripts/host/input.ts";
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

void test("qualification stages the compiled review kind and captured manifest", async () => {
	const root = await mkdtemp(path.join(tmpdir(), "sandbox-packaged-runtime-"));
	try {
		const runtime = path.join(root, "artifact");
		const workspace = path.join(root, "workspace");
		await mkdir(runtime);
		await writeFile(path.join(runtime, "review-kind.js"), "export const artifact = 'packaged';");
		await writeFile(
			path.join(runtime, "review-workflow.ts"),
			"export const meta = { name: 'fixture' };",
		);
		stageSecurityReview(workspace, runtime, undefined, "owned-marker");
		const artifact = await readFile(path.join(workspace, ".runtime/review-kind.js"), "utf8");
		assert.equal(artifact.trim(), "export const artifact = 'packaged';");
		const review = reviewInputSchema.parse(
			JSON.parse(await readFile(path.join(workspace, "review.json"), "utf8")),
		);
		assert.deepEqual(review.people, []);
		assert.equal(review.budget, null);
		assert.equal(review.feedback.enabled, true);
		assert.equal(review.feedback.measuring, true);
		assert.deepEqual(review.practices[0]?.people, []);
		const capture = asRecord(
			JSON.parse(await readFile(path.join(workspace, "INDEX.json"), "utf8")),
			"capture",
		);
		assert.ok(Array.isArray(capture.files));
		assert.match(
			await readFile(path.join(workspace, "evidence/metadata.json"), "utf8"),
			/owned-marker/u,
		);
	} finally {
		await rm(root, { recursive: true, force: true });
	}
});

void test("qualification refuses an artifact without the compiled review kind", async () => {
	const root = await mkdtemp(path.join(tmpdir(), "sandbox-missing-runtime-"));
	try {
		const runtime = path.join(root, "artifact");
		await mkdir(runtime);
		await writeFile(path.join(runtime, "review-kind.ts"), "export const artifact = 'source';");
		assert.throws(() => stageSecurityReview(path.join(root, "workspace"), runtime), {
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
