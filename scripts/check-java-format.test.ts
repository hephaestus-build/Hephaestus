import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { chmod, mkdir, mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { formatterClassPath, formatterVerdict, NOT_CHECKED } from "./check-java-format.ts";

const libraries = [
	"org.functionaljava/functionaljava",
	"com.google.guava/failureaccess",
	"com.google.guava/guava",
	"com.fasterxml.jackson.core/jackson-annotations",
	"com.fasterxml.jackson.core/jackson-core",
	"com.fasterxml.jackson.core/jackson-databind",
	"com.fasterxml.jackson.datatype/jackson-datatype-guava",
	"com.fasterxml.jackson.datatype/jackson-datatype-jdk8",
	"com.fasterxml.jackson.module/jackson-module-parameter-names",
];

/** Puts an empty JAR of a module into a Gradle cache. */
async function put(cache: string, module: string, version: string): Promise<void> {
	const directory = path.join(cache, module, version, "sha1");
	await mkdir(directory, { recursive: true });
	await writeFile(path.join(directory, `${path.basename(module)}-${version}.jar`), "");
}

void test("the class path takes the pinned formatter and the newest of each library", async (t) => {
	const cache = await mkdtemp(path.join(tmpdir(), "java-format-"));
	t.after(async () => {
		await rm(cache, { recursive: true, force: true });
	});
	await put(cache, "com.palantir.javaformat/palantir-java-format", "2.9.0");
	assert.deepEqual(formatterClassPath(cache, "2.10.0"), {
		missing: "com.palantir.javaformat/palantir-java-format/2.10.0",
	});
	for (const version of ["2.9.0", "2.10.0"]) {
		await put(cache, "com.palantir.javaformat/palantir-java-format", version);
		await put(cache, "com.palantir.javaformat/palantir-java-format-spi", version);
	}
	for (const module of libraries) {
		await put(cache, module, "9.1");
		await put(cache, module, "10.0");
	}
	const found = formatterClassPath(cache, "2.9.0");
	assert.ok("classPath" in found);
	const jars = found.classPath.split(path.delimiter).map((jar) => path.basename(jar));
	assert.equal(jars[0], "palantir-java-format-2.9.0.jar");
	assert.ok(jars.includes("guava-10.0.jar"));
	assert.equal(jars.length, 11);
});

void test("only a finding of the formatter blocks a push, not a formatter that cannot run", () => {
	const run = { status: 1, stdout: "", stderr: "" };
	assert.deepEqual(formatterVerdict({ ...run, status: 0 }), { kind: "formatted" });
	assert.deepEqual(formatterVerdict({ ...run, stdout: "server/A.java\n" }), {
		kind: "refused",
		report: "server/A.java",
	});
	assert.equal(
		formatterVerdict({ ...run, stderr: "server/A.java:3:1: error: class expected" }).kind,
		"refused",
	);
	assert.deepEqual(
		formatterVerdict({ ...run, stderr: "Error: Could not find or load main class\nCaused by" }),
		{ kind: "unavailable", reason: "Error: Could not find or load main class" },
	);
});

void test(
	"a Java that is older than the pinned one does not judge the files",
	{ skip: process.platform === "win32" },
	async (t) => {
		const home = await mkdtemp(path.join(tmpdir(), "java-format-"));
		t.after(async () => {
			await rm(home, { recursive: true, force: true });
		});
		const cache = path.join(home, "caches/modules-2/files-2.1");
		const catalog = await readFile("server/gradle/libs.versions.toml", "utf8");
		const pinned = /^palantir-java-format = "(?<version>[^"]+)"$/mu.exec(catalog)?.groups?.version;
		assert.ok(pinned !== undefined);
		await put(cache, "com.palantir.javaformat/palantir-java-format", pinned);
		await put(cache, "com.palantir.javaformat/palantir-java-format-spi", pinned);
		for (const module of libraries) {
			await put(cache, module, "1.0");
		}
		const java = path.join(home, "bin/java");
		await mkdir(path.dirname(java));
		// It accepts every file, so only its version can stop it.
		const check = async (version: string) => {
			await writeFile(java, `#!/bin/sh\necho "openjdk ${version} 2021-09-14"\n`);
			await chmod(java, 0o755);
			return spawnSync(process.execPath, ["scripts/check-java-format.ts", "A.java"], {
				env: { ...process.env, GRADLE_USER_HOME: home, JAVA_HOME: home },
				encoding: "utf8",
			});
		};
		const old = await check("17.0.1");
		assert.equal(old.status, NOT_CHECKED, old.stderr);
		assert.match(old.stdout, /It needs Java/u);
		const required = await readFile(".java-version", "utf8");
		const current = await check(`${required.trim()}.0.1`);
		assert.equal(current.status, 0, current.stderr);
	},
);
