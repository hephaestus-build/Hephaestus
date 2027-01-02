import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { environmentForGitFixture } from "./git-environment.ts";
import { readObjects } from "./git-objects.ts";

void test("a folder or a missing file between two files does not shift their text", (t) => {
	const cwd = mkdtempSync(path.join(tmpdir(), "git-objects-"));
	t.after(() => rmSync(cwd, { recursive: true, force: true }));
	const git = (...args: string[]) =>
		execFileSync("git", args, { cwd, env: environmentForGitFixture(), stdio: "ignore" });
	mkdirSync(path.join(cwd, "folder"));
	writeFileSync(path.join(cwd, "folder/inner.txt"), "inner\n");
	writeFileSync(path.join(cwd, "first.txt"), "größer\nsecond line");
	writeFileSync(path.join(cwd, "last.txt"), "");
	git("init", "--quiet");
	git("add", "--all");
	git("-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "--quiet", "-m", "x");
	const names = ["first.txt", "folder", "absent.txt", "last.txt", "folder/inner.txt"];
	assert.deepEqual(
		[
			...readObjects(
				cwd,
				names.map((name) => `HEAD:${name}`),
			),
		],
		[
			["HEAD:first.txt", "größer\nsecond line"],
			["HEAD:last.txt", ""],
			["HEAD:folder/inner.txt", "inner\n"],
		],
	);
});
