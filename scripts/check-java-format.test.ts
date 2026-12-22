import assert from "node:assert/strict";
import { mkdir, mkdtemp, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { formatterClassPath, formatterVerdict } from "./check-java-format.ts";

void test("the class path takes the pinned formatter and the newest of each library", async (t) => {
	const cache = await mkdtemp(path.join(tmpdir(), "java-format-"));
	t.after(async () => {
		await rm(cache, { recursive: true, force: true });
	});
	const put = async (module: string, version: string) => {
		const directory = path.join(cache, module, version, "sha1");
		await mkdir(directory, { recursive: true });
		await writeFile(path.join(directory, `${path.basename(module)}-${version}.jar`), "");
	};
	await put("com.palantir.javaformat/palantir-java-format", "2.9.0");
	assert.deepEqual(formatterClassPath(cache, "2.10.0"), {
		missing: "com.palantir.javaformat/palantir-java-format/2.10.0",
	});
	for (const version of ["2.9.0", "2.10.0"]) {
		await put("com.palantir.javaformat/palantir-java-format", version);
		await put("com.palantir.javaformat/palantir-java-format-spi", version);
	}
	for (const module of [
		"org.functionaljava/functionaljava",
		"com.google.guava/failureaccess",
		"com.google.guava/guava",
		"com.fasterxml.jackson.core/jackson-annotations",
		"com.fasterxml.jackson.core/jackson-core",
		"com.fasterxml.jackson.core/jackson-databind",
		"com.fasterxml.jackson.datatype/jackson-datatype-guava",
		"com.fasterxml.jackson.datatype/jackson-datatype-jdk8",
		"com.fasterxml.jackson.module/jackson-module-parameter-names",
	]) {
		await put(module, "9.1");
		await put(module, "10.0");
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
