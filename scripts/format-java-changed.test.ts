import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { chmod, mkdir, mkdtemp, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { changedPaths } from "./check-affected.ts";
import { formatterLibraries, isFormattedJava } from "./check-java-format.ts";
import { touchesJavaFormat } from "./format-java-changed.ts";
import { environmentForGitFixture } from "./lib/git-environment.ts";
import { CAPTURE_LIMIT_BYTES } from "./lib/process.ts";

void test("a change formats Java only when it touches a file that Spotless formats", () => {
	assert.equal(touchesJavaFormat(["server/application/src/main/java/A.java"]), true);
	assert.equal(touchesJavaFormat(["server/application/src/test/java/ATest.java"]), true);
	assert.equal(touchesJavaFormat(["server/build.gradle.kts"]), true);
	assert.equal(touchesJavaFormat(["server/generated-clients/build.gradle.kts"]), true);
	assert.equal(touchesJavaFormat(["server/gradle/libs.versions.toml"]), true);
	assert.equal(touchesJavaFormat(["server/buildscript-gradle.lockfile"]), true);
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
			// Only these files skip Gradle, so each Java target must be one of them.
			assert.equal(isFormattedJava(example), glob.endsWith(".java"), example);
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
		git("config", "user.name", "Test");
		git("config", "user.email", "test@example.invalid");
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

void test("a Java file whose name Git would quote is still selected", async () => {
	// With core.quotePath on (Git's default), a newline-delimited read returns "…/Caf\303\251.java" in quotes,
	// whose last character is a quote, so the file would not end with .java.
	const directory = await mkdtemp(path.join(tmpdir(), "format-java-quoted-"));
	const git = (...args: string[]) =>
		execFileSync("git", ["-c", "core.quotePath=true", ...args], {
			cwd: directory,
			encoding: "utf8",
			env: environmentForGitFixture(),
			maxBuffer: CAPTURE_LIMIT_BYTES,
		});
	try {
		git("init", "--quiet", "--initial-branch=main");
		git("config", "user.name", "Test");
		git("config", "user.email", "test@example.invalid");
		// In the repository, so the Git processes that changedPaths starts read it too, whatever the global config says.
		git("config", "core.quotePath", "true");
		await writeFile(path.join(directory, "README.md"), "fixture\n");
		git("add", ".");
		git("-c", "commit.gpgsign=false", "commit", "--quiet", "-m", "base");
		git("switch", "--quiet", "-c", "change");
		const java = path.join(directory, "server/application/src/main/java");
		await mkdir(java, { recursive: true });
		await writeFile(path.join(java, "Caf\u00E9.java"), "class Cafe {}\n");
		const paths = changedPaths("main", directory);
		assert.deepEqual(paths, ["server/application/src/main/java/Caf\u00E9.java"]);
		assert.equal(touchesJavaFormat(paths), true);
	} finally {
		await rm(directory, { recursive: true, force: true });
	}
});

void test("vp run format reaches Java through the changed-files step, not format:java directly", () => {
	// The selection only helps if the format group runs it; a group that names format:java again starts Gradle
	// for every change.
	const config = readFileSync(new URL("../vite.config.ts", import.meta.url), "utf8");
	const group = /\bformat: group\(\[(?<members>[^\]]*)\]\)/u.exec(config)?.groups?.members ?? "";
	const members = new Set(
		[...group.matchAll(/"(?<name>[^"]+)"/gu)].map((match) => match.groups?.name),
	);
	assert.ok(members.has("format:java:changed"), "the format group runs format:java:changed");
	assert.ok(!members.has("format:java"), "the format group does not run format:java directly");
	assert.match(config, /"format:java:changed": run\("node scripts\/format-java-changed\.ts"\)/u);
});

void test(
	"--check names a changed Java file with a wrong format, and leaves a missing formatter to Spotless",
	{ skip: process.platform === "win32" },
	async (t) => {
		const home = await mkdtemp(path.join(tmpdir(), "format-java-check-"));
		t.after(async () => {
			await rm(home, { recursive: true, force: true });
		});
		const directory = path.join(home, "repository");
		await mkdir(directory);
		const git = (...args: string[]) =>
			execFileSync("git", args, { cwd: directory, env: environmentForGitFixture() });
		const check = (base = "main") =>
			spawnSync(
				process.execPath,
				[path.join(import.meta.dirname, "format-java-changed.ts"), "--check", "--base", base],
				{
					cwd: directory,
					encoding: "utf8",
					env: environmentForGitFixture({ GRADLE_USER_HOME: home, JAVA_HOME: home }),
					maxBuffer: CAPTURE_LIMIT_BYTES,
				},
			);
		git("init", "--quiet", "--initial-branch=main");
		git("config", "user.name", "Test");
		git("config", "user.email", "test@example.invalid");
		git("-c", "commit.gpgsign=false", "commit", "--quiet", "--allow-empty", "-m", "base");
		const unchanged = check();
		assert.equal(unchanged.status, 0, unchanged.stderr);
		assert.match(unchanged.stdout, /The format of 0 changed Java files is right/u);

		const unknownBase = check("no-such-base");
		assert.equal(unknownBase.status, 0, unknownBase.stderr);
		assert.match(unknownBase.stdout, /^::notice::.*The changed paths are unknown/u);

		const file = "server/application/src/main/java/A.java";
		await mkdir(path.join(directory, path.dirname(file)), { recursive: true });
		await writeFile(path.join(directory, file), "class A{}\n");
		const missing = check();
		assert.equal(missing.status, 0, missing.stderr);
		assert.match(missing.stdout, /::notice::Spotless alone checks the Java format/u);

		const catalog = readFileSync(
			new URL("../server/gradle/libs.versions.toml", import.meta.url),
			"utf8",
		);
		const pinned = /^palantir-java-format = "(?<version>[^"]+)"$/mu.exec(catalog)?.groups?.version;
		assert.ok(pinned !== undefined);
		for (const module of [
			"com.palantir.javaformat/palantir-java-format",
			"com.palantir.javaformat/palantir-java-format-spi",
			...formatterLibraries,
		]) {
			const jars = path.join(home, "caches/modules-2/files-2.1", module, pinned, "sha1");
			await mkdir(jars, { recursive: true });
			await writeFile(path.join(jars, `${path.basename(module)}-${pinned}.jar`), "");
		}
		// It answers like the pinned Java and like a formatter that would change every file.
		const required = readFileSync(new URL("../.java-version", import.meta.url), "utf8").trim();
		await mkdir(path.join(home, "bin"));
		await writeFile(
			path.join(home, "bin/java"),
			`#!/bin/sh\n[ "$1" = --version ] && echo "openjdk ${required}.0.1" && exit 0\nfor file; do :; done\necho "$file"\nexit 1\n`,
		);
		await chmod(path.join(home, "bin/java"), 0o755);
		const refused = check();
		assert.equal(refused.status, 1, refused.stdout);
		assert.match(
			refused.stderr,
			/The Java format is wrong[\s\S]*server\/application\/src\/main\/java\/A\.java/u,
		);
	},
);
