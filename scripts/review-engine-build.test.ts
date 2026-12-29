import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { minimatch } from "minimatch";

import { pathFilters } from "./check-affected.ts";
import { environmentForGitFixture } from "./lib/git-environment.ts";
import { reviewEngineBuild, reviewEngineInputs } from "./review-engine-build.ts";

void test("CI rebuilds the sandbox and the server when any input of the review engine changes", () => {
	const filters = pathFilters(readFileSync(".github/workflows/cicd.yml", "utf8"));
	const inputs = reviewEngineInputs(process.cwd());
	assert.ok(inputs.length > 0);
	for (const image of ["agent-images", "server-image"]) {
		const patterns = filters[image];
		assert.ok(patterns);
		for (const file of inputs) {
			assert.ok(
				patterns.some((pattern) => minimatch(file, pattern, { dot: true })),
				`${image}: ${file}`,
			);
		}
	}
});

void test("the same review sources give the same build across checkouts, independently of the Mentor", (t) => {
	const agent = "server/application/src/main/resources/agent/";
	const guide = "docs/contributor/practice-feedback-language.mdx";
	const contents = "## Before\nIgnored\n## Writing feedback\nRule\n## After\nIgnored";
	const files = [
		`${agent}pi-runner.ts`,
		`${agent}pi-workflow.ts`,
		"docker/agents/pi/Dockerfile",
		`${agent}feedback-style.md`,
		`${agent}review-feedback-work.md`,
		`${agent}review-feedback-page.md`,
		"server/application/src/main/resources/workflows/feedback.ts",
		`${agent}turn.ts`,
		`${agent}pi-workflow.test.ts`,
		"docker/agents/pi/runtime.test.ts",
	];
	const env = environmentForGitFixture();
	function checkout(paths: string[]): string {
		const root = mkdtempSync(path.join(tmpdir(), "engine-"));
		t.after(() => rmSync(root, { force: true, recursive: true }));
		execFileSync("git", ["init", "-q"], { cwd: root, env });
		for (const file of [...paths, guide]) {
			mkdirSync(path.dirname(path.join(root, file)), { recursive: true });
			writeFileSync(path.join(root, file), file === guide ? contents : file);
		}
		execFileSync("git", ["add", "."], { cwd: root, env });
		return root;
	}
	const root = checkout(files);
	const original = reviewEngineBuild(root);
	assert.match(original, /^[0-9a-f]{64}$/u);
	assert.equal(reviewEngineBuild(checkout(files.toReversed())), original);
	writeFileSync(path.join(root, guide), contents.replace("Rule", "Another rule"));
	assert.notEqual(reviewEngineBuild(root), original);
	writeFileSync(
		path.join(root, guide),
		contents.replaceAll("Ignored", "Edited").replaceAll("\n", "\r\n"),
	);
	assert.equal(reviewEngineBuild(root), original);
	for (const file of files.slice(7)) {
		writeFileSync(path.join(root, file), "Mentor changed");
	}
	assert.equal(reviewEngineBuild(root), original);
	for (const file of files.slice(0, 7)) {
		writeFileSync(path.join(root, file), "changed");
		assert.notEqual(reviewEngineBuild(root), original, file);
		writeFileSync(path.join(root, file), file);
	}
});
