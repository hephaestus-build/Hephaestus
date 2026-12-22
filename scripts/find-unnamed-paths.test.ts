import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { pathFilters } from "./check-affected.ts";
import { filterLines, unnamedPaths } from "./find-unnamed-paths.ts";
import { environmentForGitFixture } from "./lib/git-environment.ts";

const source = readFileSync(".github/workflows/cicd.yml", "utf8");

void test("the lines of the workflow hold the same filters as its YAML", () => {
	assert.deepEqual(filterLines(source), pathFilters(source));
});

void test("a path that every matching leg excludes is unnamed, as is one that no leg matches", () => {
	const filters = {
		webapp: ["webapp/**"],
		extension: ["extension/**"],
		server: ["server/**", "!server/**/AGENTS.md"],
		tooling: ["*", "scripts/**"],
	};
	assert.deepEqual(
		unnamedPaths(
			["webapp/.storybook/main.ts", ".gitignore", "server/A.java", "server/x/AGENTS.md", "new/a"],
			filters,
		),
		["server/x/AGENTS.md", "new/a"],
	);
	assert.throws(
		() => unnamedPaths(["a"], { ...filters, tooling: [] }),
		/no path filter for tooling/u,
	);
});

void test("a dot at the start of a folder name makes it another folder", () => {
	const twins = [
		".docs/a.mdx",
		"github/ci.yml",
		".webapp/src/main.tsx",
		".server/A.java",
		"changeset/a.md",
	];
	assert.deepEqual(unnamedPaths(twins, filterLines(source)), twins);
	assert.deepEqual(
		unnamedPaths(["docs/a.mdx", ".github/ci.yml", ".gitignore", "docs/.x/.y"], filterLines(source)),
		[],
	);
});

void test("a diff with a new top-level folder selects every leg, and one without it does not", (t) => {
	const repo = mkdtempSync(path.join(tmpdir(), "unnamed-paths-"));
	t.after(() => {
		rmSync(repo, { recursive: true, force: true });
	});
	const env = environmentForGitFixture();
	const git = (...args: string[]) =>
		execFileSync("git", args, { cwd: repo, env, encoding: "utf8" }).trim();
	const commit = (file: string) => {
		mkdirSync(path.dirname(path.join(repo, file)), { recursive: true });
		writeFileSync(path.join(repo, file), file);
		git("add", ".");
		git("-c", "user.name=Test", "-c", "user.email=test@example.invalid", "commit", "-qm", file);
		return git("rev-parse", "HEAD");
	};
	git("init", "--quiet");
	mkdirSync(path.join(repo, ".github/workflows"), { recursive: true });
	writeFileSync(path.join(repo, ".github/workflows/cicd.yml"), source);
	const output = path.join(repo, "output.txt");
	const run = (base: string) => {
		writeFileSync(output, "");
		const result = spawnSync(
			process.execPath,
			[path.join(import.meta.dirname, "find-unnamed-paths.ts"), "--from", base],
			{ cwd: repo, env: { ...env, GITHUB_OUTPUT: output }, encoding: "utf8" },
		);
		assert.equal(result.status, 0, result.stderr);
		return readFileSync(output, "utf8");
	};
	const first = commit("webapp/src/main.tsx");
	const second = commit("docs/a page.mdx");
	assert.equal(run(first), "found=false\n");
	commit("a new folder/ü.txt");
	assert.equal(run(second), "found=true\n");
});
