import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { environmentForGitFixture } from "./lib/git-environment.ts";

const CHECKER = path.join(import.meta.dirname, "check-source-use-contract-immutability.ts");

const CONTRACTS = "server/application/src/main/resources/contracts/source-use";

type Git = (...args: string[]) => string;

/** A throwaway repo with one published contract version on `main`, and a branch checked out. */
function repoWithPublishedContract(): { repo: string; git: Git } {
	const repo = mkdtempSync(path.join(tmpdir(), "contract-immutability-"));
	const git: Git = (...args) =>
		execFileSync("git", args, {
			cwd: repo,
			encoding: "utf8",
			stdio: ["ignore", "pipe", "pipe"],
			env: environmentForGitFixture(),
		});
	git("init", "--quiet", "--initial-branch=main");
	git("config", "user.email", "test@example.invalid");
	git("config", "user.name", "Test");
	mkdirSync(path.join(repo, CONTRACTS, "1.0.0"), { recursive: true });
	writeFileSync(path.join(repo, CONTRACTS, "1.0.0", "catalog.json"), '{"version":"1.0.0"}\n');
	git("add", "-A");
	git("commit", "--quiet", "-m", "publish 1.0.0");
	git("checkout", "--quiet", "-b", "feature");
	return { repo, git };
}

function runChecker(repo: string): string {
	// Two of these tests expect the checker to throw; without capturing stderr its stack trace
	// prints on every successful run.
	return execFileSync(process.execPath, [CHECKER], {
		cwd: repo,
		encoding: "utf8",
		stdio: ["ignore", "pipe", "pipe"],
		env: environmentForGitFixture({ CONTRACT_BASE_REF: "main", GITHUB_BASE_REF: "" }),
	});
}

await test("passes and says what it verified when published contracts are untouched", (t) => {
	const { repo, git } = repoWithPublishedContract();
	t.after(() => rmSync(repo, { recursive: true, force: true }));
	writeFileSync(path.join(repo, "unrelated.txt"), "change something else\n");
	git("add", "-A");
	git("commit", "--quiet", "-m", "unrelated change");

	assert.match(runChecker(repo), /1 published version\(s\) unchanged/u);
});

await test("fails when a published contract file is edited", (t) => {
	const { repo, git } = repoWithPublishedContract();
	t.after(() => rmSync(repo, { recursive: true, force: true }));
	writeFileSync(
		path.join(repo, CONTRACTS, "1.0.0", "catalog.json"),
		'{"version":"1.0.0","sneaked":true}\n',
	);
	git("add", "-A");
	git("commit", "--quiet", "-m", "mutate published contract");

	assert.throws(() => runChecker(repo), /1\.0\.0 is immutable/u);
});

await test("fails when the newest published contract version is deleted without a replacement", (t) => {
	const { repo, git } = repoWithPublishedContract();
	t.after(() => rmSync(repo, { recursive: true, force: true }));
	git("rm", "--quiet", "-r", path.join(CONTRACTS, "1.0.0"));
	git("commit", "--quiet", "-m", "delete published contract");

	assert.throws(() => runChecker(repo), /1\.0\.0 is immutable/u);
});

await test("an older published version may leave the tree whole, but not in part", (t) => {
	const { repo, git } = repoWithPublishedContract();
	t.after(() => rmSync(repo, { recursive: true, force: true }));
	git("checkout", "--quiet", "main");
	mkdirSync(path.join(repo, CONTRACTS, "1.1.0"), { recursive: true });
	writeFileSync(path.join(repo, CONTRACTS, "1.1.0", "catalog.json"), '{"version":"1.1.0"}\n');
	writeFileSync(path.join(repo, CONTRACTS, "1.0.0", "schema.json"), '{"older":true}\n');
	git("add", "-A");
	git("commit", "--quiet", "-m", "publish 1.1.0");
	git("checkout", "--quiet", "-B", "feature");

	git("rm", "--quiet", path.join(CONTRACTS, "1.0.0", "schema.json"));
	git("commit", "--quiet", "-m", "remove one file of 1.0.0");
	assert.throws(() => runChecker(repo), /1\.0\.0 is immutable/u);

	git("rm", "--quiet", "-r", path.join(CONTRACTS, "1.0.0"));
	git("commit", "--quiet", "-m", "retire 1.0.0");
	assert.match(
		runChecker(repo),
		/1 published version\(s\) unchanged .*\(1\.1\.0\); retired whole: 1\.0\.0/u,
	);
});

await test("a new version can replace the newest published version only as a whole", (t) => {
	const { repo, git } = repoWithPublishedContract();
	t.after(() => rmSync(repo, { recursive: true, force: true }));
	mkdirSync(path.join(repo, CONTRACTS, "1.1.0"), { recursive: true });
	writeFileSync(path.join(repo, CONTRACTS, "1.1.0", "catalog.json"), '{"version":"1.1.0"}\n');
	git("add", "-A");
	git("commit", "--quiet", "-m", "publish 1.1.0");

	assert.match(runChecker(repo), /1 published version\(s\) unchanged/u);

	writeFileSync(path.join(repo, CONTRACTS, "1.0.0", "catalog.json"), '{"changed":true}\n');
	assert.throws(() => runChecker(repo), /1\.0\.0 is immutable/u);

	git("rm", "--quiet", "-rf", path.join(CONTRACTS, "1.0.0"));
	git("commit", "--quiet", "-m", "retire 1.0.0");
	assert.match(runChecker(repo), /retired whole: 1\.0\.0/u);
});

await test("a retired version cannot return, and a new version must be above the newest", (t) => {
	const { repo, git } = repoWithPublishedContract();
	t.after(() => rmSync(repo, { recursive: true, force: true }));
	git("checkout", "--quiet", "main");
	mkdirSync(path.join(repo, CONTRACTS, "1.1.0"), { recursive: true });
	writeFileSync(path.join(repo, CONTRACTS, "1.1.0", "catalog.json"), '{"version":"1.1.0"}\n');
	git("add", "-A");
	git("commit", "--quiet", "-m", "publish 1.1.0");
	git("rm", "--quiet", "-r", path.join(CONTRACTS, "1.0.0"));
	git("commit", "--quiet", "-m", "retire 1.0.0");
	git("checkout", "--quiet", "-B", "feature");

	mkdirSync(path.join(repo, CONTRACTS, "1.0.0"), { recursive: true });
	writeFileSync(
		path.join(repo, CONTRACTS, "1.0.0", "catalog.json"),
		'{"version":"1.0.0","changed":true}\n',
	);
	git("add", "-A");
	git("commit", "--quiet", "-m", "bring 1.0.0 back with other bytes");
	assert.throws(
		() => runChecker(repo),
		/1\.0\.0 is not above the newest published version 1\.1\.0/u,
	);

	git("rm", "--quiet", "-r", path.join(CONTRACTS, "1.0.0"));
	mkdirSync(path.join(repo, CONTRACTS, "1.2.0"), { recursive: true });
	writeFileSync(path.join(repo, CONTRACTS, "1.2.0", "catalog.json"), '{"version":"1.2.0"}\n');
	git("add", "-A");
	git("commit", "--quiet", "-m", "publish 1.2.0 instead");
	assert.match(runChecker(repo), /1 published version\(s\) unchanged/u);
});

await test("reports honestly when nothing is published at the merge base", (t) => {
	const repo = mkdtempSync(path.join(tmpdir(), "contract-immutability-empty-"));
	t.after(() => rmSync(repo, { recursive: true, force: true }));
	const git: Git = (...args) =>
		execFileSync("git", args, {
			cwd: repo,
			encoding: "utf8",
			stdio: ["ignore", "pipe", "pipe"],
			env: environmentForGitFixture(),
		});
	git("init", "--quiet", "--initial-branch=main");
	git("config", "user.email", "test@example.invalid");
	git("config", "user.name", "Test");
	writeFileSync(path.join(repo, "readme.md"), "no contracts yet\n");
	git("add", "-A");
	git("commit", "--quiet", "-m", "initial");
	git("checkout", "--quiet", "-b", "feature");
	mkdirSync(path.join(repo, CONTRACTS, "1.0.0"), { recursive: true });
	writeFileSync(path.join(repo, CONTRACTS, "1.0.0", "catalog.json"), '{"version":"1.0.0"}\n');
	git("add", "-A");
	git("commit", "--quiet", "-m", "introduce the contract");

	// The introducing PR has nothing to protect yet, and the check must say so rather than print
	// nothing — silence is what let it pass vacuously from the wrong directory.
	assert.match(runChecker(repo), /no version is published/u);
});

await test("runs from a subdirectory", (t) => {
	const { repo, git } = repoWithPublishedContract();
	t.after(() => rmSync(repo, { recursive: true, force: true }));
	writeFileSync(
		path.join(repo, CONTRACTS, "1.0.0", "catalog.json"),
		'{"version":"1.0.0","sneaked":true}\n',
	);
	git("add", "-A");
	git("commit", "--quiet", "-m", "mutate published contract");

	assert.throws(() => runChecker(path.join(repo, "server")), /1\.0\.0 is immutable/u);
});
