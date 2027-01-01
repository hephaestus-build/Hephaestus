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

void test("CI rebuilds the server when any input of the review engine changes", () => {
	const filters = pathFilters(readFileSync(".github/workflows/cicd.yml", "utf8"));
	const inputs = reviewEngineInputs(process.cwd());
	assert.ok(inputs.length > 0);
	const patterns = filters["server-image"];
	assert.ok(patterns);
	for (const file of inputs) {
		assert.ok(
			patterns.some((pattern) => minimatch(file, pattern, { dot: true })),
			file,
		);
	}
});

void test("the same runtime sources give the same build across checkouts, independently of its tests", (t) => {
	const inputs = [
		"runtime/package.json",
		"runtime/build.ts",
		"runtime/supervisor.ts",
		"runtime/engine.capnp",
		"runtime/src/reviews/runs/review.ts",
		"runtime/src/reviews/workflows/graph/publish.ts",
	];
	const others = [
		"runtime/README.md",
		"runtime/test/text.ts",
		"runtime/src/reviews/workflows/catalog/packages.test.ts",
		"server/openapi.yaml",
	];
	const env = environmentForGitFixture();
	function checkout(paths: string[]): string {
		const root = mkdtempSync(path.join(tmpdir(), "engine-"));
		t.after(() => rmSync(root, { force: true, recursive: true }));
		execFileSync("git", ["init", "-q"], { cwd: root, env });
		for (const file of paths) {
			mkdirSync(path.dirname(path.join(root, file)), { recursive: true });
			writeFileSync(path.join(root, file), file);
		}
		execFileSync("git", ["add", "."], { cwd: root, env });
		return root;
	}
	const root = checkout([...inputs, ...others]);
	const original = reviewEngineBuild(root);
	assert.match(original, /^[0-9a-f]{64}$/u);
	assert.equal(reviewEngineBuild(checkout([...others, ...inputs].toReversed())), original);
	for (const file of others) {
		writeFileSync(path.join(root, file), "changed");
	}
	assert.equal(reviewEngineBuild(root), original);
	for (const file of inputs) {
		writeFileSync(path.join(root, file), "changed");
		assert.notEqual(reviewEngineBuild(root), original, file);
		writeFileSync(path.join(root, file), file);
	}
});
