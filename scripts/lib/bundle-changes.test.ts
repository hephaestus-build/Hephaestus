import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { after, test } from "node:test";

import { bundleChanges, bundleRenames } from "./bundle-changes.ts";

const root = mkdtempSync(path.join(tmpdir(), "bundle-changes-"));
after(() => rmSync(root, { recursive: true, force: true }));

const git = (...args: string[]) =>
	execFileSync("git", args, {
		cwd: root,
		encoding: "utf8",
		env: {
			...process.env,
			GIT_AUTHOR_NAME: "test",
			GIT_AUTHOR_EMAIL: "test@invalid",
			GIT_COMMITTER_NAME: "test",
			GIT_COMMITTER_EMAIL: "test@invalid",
		},
	}).trim();

/** Commits one file and returns the commit. */
function commit(file: string, content: string): string {
	mkdirSync(path.dirname(path.join(root, file)), { recursive: true });
	writeFileSync(path.join(root, file), content);
	git("add", file);
	git("-c", "commit.gpgsign=false", "commit", "-q", "-m", file);
	return git("rev-parse", "HEAD");
}

git("init", "-q", "-b", "main");
const main = commit("webapp/src/a.ts", "a");
// A merge group's queue: an entry that changes the web app, one that changes only the server, and
// the group's own entry, which changes the web app again.
const ahead = commit("webapp/src/b.ts", "b");
commit("server/Main.java", "class Main {}");
commit("webapp/src/c.ts", "c");

const inputs = ["webapp", "package.json"];

void test("a pull request is one change against its merge base", () => {
	assert.deepEqual(bundleChanges(root, main, false, inputs), [{ before: main, after: "HEAD" }]);
});

void test("a merge group judges each entry against the one before it, skipping entries that change no bundle input", () => {
	// Measured from main as one change, the entry ahead's growth would count against the group's own
	// entry. The server entry builds the bundle of the entry ahead, so the group's entry compares with that.
	assert.deepEqual(bundleChanges(root, main, true, inputs), [
		{ before: main, after: ahead },
		{ before: ahead, after: "HEAD" },
	]);
});

void test("a merge group whose entries change no bundle input judges nothing", () => {
	assert.deepEqual(bundleChanges(root, ahead, true, ["package.json"]), []);
});

void test("a rename is a file that kept most of its lines, and a replaced file is none", () => {
	const lines = Array.from({ length: 20 }, (_, at) => `line ${at}`).join("\n");
	commit("webapp/src/routes/page.tsx", lines);
	const before = commit("webapp/src/routes/gone.tsx", "one page\nwith its own words");
	git("mv", "webapp/src/routes/page.tsx", "webapp/src/page.route.tsx");
	git("rm", "-q", "webapp/src/routes/gone.tsx");
	const renamed: [string, string][] = [["src/routes/page.tsx", "src/page.route.tsx"]];
	// This checkout's own build holds what is not committed yet.
	assert.deepEqual(bundleRenames(root, { before, after: "HEAD" }), renamed);
	const later = commit("webapp/src/new.tsx", "another screen\nthat has nothing of the old one");
	assert.deepEqual(bundleRenames(root, { before, after: later }), renamed);
});
