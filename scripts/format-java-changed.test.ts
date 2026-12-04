import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { mkdir, mkdtemp, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { touchesJavaFormat } from "./format-java-changed.ts";
import { environmentForGitFixture } from "./lib/git-environment.ts";
import { CAPTURE_LIMIT_BYTES } from "./lib/process.ts";

void test("a change formats Java only when it touches a file that Spotless formats", () => {
	assert.equal(touchesJavaFormat(["server/application/src/main/java/A.java"]), true);
	assert.equal(touchesJavaFormat(["server/application/src/test/java/ATest.java"]), true);
	assert.equal(touchesJavaFormat(["server/build.gradle.kts"]), true);
	assert.equal(touchesJavaFormat(["server/generated-clients/build.gradle.kts"]), true);
	assert.equal(touchesJavaFormat(["server/gradle/libs.versions.toml"]), true);
	assert.equal(touchesJavaFormat(["webapp/src/a.tsx", "docs/a.mdx", ".changeset/a.md"]), false);
	assert.equal(
		touchesJavaFormat(["server/application/src/main/resources/db/changelog/next/1_a.xml"]),
		false,
	);
	assert.equal(touchesJavaFormat([]), false);
});

void test("every Spotless target is a file the selection counts", () => {
	// A new target, such as a `misc` step for XML, would go unformatted by `vp run format` until the
	// selection names it.
	for (const build of ["server/build.gradle.kts", "server/application/build.gradle.kts"]) {
		const source = readFileSync(new URL(`../${build}`, import.meta.url), "utf8");
		const block = /\nspotless \{(?<body>[\s\S]*?)\n\}/u.exec(source)?.groups?.body ?? "";
		const targets = [...block.matchAll(/"(?<glob>[^"]+)"/gu)]
			.map((match) => match.groups?.glob ?? "")
			.filter((glob) => glob.includes("*"));
		assert.notDeepEqual(targets, [], `${build} declares no Spotless target`);
		for (const glob of targets) {
			const example = path.posix.join(
				path.posix.dirname(build),
				glob.replaceAll("**/", "").replaceAll("*", "Example"),
			);
			assert.equal(touchesJavaFormat([example]), true, `${build} formats ${glob}`);
		}
	}
});

void test("a change without Java or Gradle files starts no Gradle", async () => {
	const directory = await mkdtemp(path.join(tmpdir(), "format-java-changed-"));
	const git = (...args: string[]) =>
		execFileSync("git", args, {
			cwd: directory,
			encoding: "utf8",
			env: environmentForGitFixture(),
			maxBuffer: CAPTURE_LIMIT_BYTES,
		});
	try {
		git("init", "--quiet", "--initial-branch=main");
		await writeFile(path.join(directory, "README.md"), "fixture\n");
		git("add", ".");
		git("-c", "commit.gpgsign=false", "commit", "--quiet", "-m", "base");
		git("switch", "--quiet", "-c", "change");
		await mkdir(path.join(directory, "webapp"), { recursive: true });
		await writeFile(path.join(directory, "webapp/a.tsx"), "export {};\n");
		const result = spawnSync(
			process.execPath,
			[path.join(import.meta.dirname, "format-java-changed.ts"), "--base", "main"],
			{
				cwd: directory,
				encoding: "utf8",
				env: environmentForGitFixture(),
				maxBuffer: CAPTURE_LIMIT_BYTES,
			},
		);
		assert.equal(result.status, 0, result.stderr);
		assert.match(result.stdout, /format:java skipped/u);
	} finally {
		await rm(directory, { recursive: true, force: true });
	}
});
