// Checks the format of the named Java files without Gradle, in seconds. It runs the formatter that Spotless pins, from
// the Gradle cache of this machine. CI runs Spotless, which decides. `vp run format` repairs through the same formatter.

import { spawnSync } from "node:child_process";
import { existsSync, readdirSync, readFileSync } from "node:fs";
import { homedir } from "node:os";
import path from "node:path";
import process from "node:process";

import { CAPTURE_LIMIT_BYTES } from "./lib/process.ts";

/** The exit status that says the files were not checked here, which is neither a pass nor a failure. */
export const NOT_CHECKED = 75;

const root = path.resolve(import.meta.dirname, "..");

// The formatter and what it needs at run time. Only the formatter's own version decides the format.
export const formatterLibraries = [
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

const directories = (parent: string) => (existsSync(parent) ? readdirSync(parent) : []);

/** The class path of the formatter from a Gradle cache, or the module that the cache does not hold. */
export function formatterClassPath(
	cache: string,
	version: string,
): { classPath: string } | { missing: string } {
	const jars: string[] = [];
	for (const module of [
		`com.palantir.javaformat/palantir-java-format/${version}`,
		`com.palantir.javaformat/palantir-java-format-spi/${version}`,
		...formatterLibraries,
	]) {
		const [group = "", name = "", pinned] = module.split("/");
		const versions = directories(path.join(cache, group, name)).toSorted((left, right) =>
			right.localeCompare(left, "en", { numeric: true }),
		);
		const jar = (pinned === undefined ? versions : [pinned])
			.flatMap((candidate) =>
				directories(path.join(cache, group, name, candidate)).map((hash) =>
					path.join(cache, group, name, candidate, hash, `${name}-${candidate}.jar`),
				),
			)
			.find((file) => existsSync(file));
		if (jar === undefined) {
			return { missing: module };
		}
		jars.push(jar);
	}
	return { classPath: jars.join(path.delimiter) };
}

export type FormatterVerdict =
	| { kind: "formatted" }
	| { kind: "refused"; report: string }
	| { kind: "unavailable"; reason: string };

/**
 * What a run of the formatter says about the files. It names each file that it would change on standard output, and a
 * syntax error on standard error. A failure without either is the machine's, not the change's.
 */
export function formatterVerdict(result: {
	status: number | null;
	stdout: string;
	stderr: string;
}): FormatterVerdict {
	if (result.status === 0) {
		return { kind: "formatted" };
	}
	if (result.stdout.trim() !== "") {
		return { kind: "refused", report: result.stdout.trim() };
	}
	if (/\.java:\d+:\d+: error: /u.test(result.stderr)) {
		return { kind: "refused", report: result.stderr.trim() };
	}
	return { kind: "unavailable", reason: result.stderr.trim().split("\n")[0] ?? "" };
}

/** Whether Spotless formats this file as Java (`server/application/build.gradle.kts`). */
export function isFormattedJava(file: string): boolean {
	return /^server\/application\/src\/(?:main|migrations|test)\/java\/.+\.java$/u.test(file);
}

/** Checks the files, or rewrites those with a wrong format. */
export function formatJava(files: readonly string[], mode: "check" | "write"): FormatterVerdict {
	const catalog = readFileSync(path.join(root, "server/gradle/libs.versions.toml"), "utf8");
	const version = /^palantir-java-format = "(?<version>[^"]+)"$/mu.exec(catalog)?.groups?.version;
	if (version === undefined) {
		throw new Error("server/gradle/libs.versions.toml pins no palantir-java-format");
	}
	const cache = path.join(
		process.env.GRADLE_USER_HOME ?? path.join(homedir(), ".gradle"),
		"caches/modules-2/files-2.1",
	);
	const formatter = formatterClassPath(cache, version);
	if ("missing" in formatter) {
		return { kind: "unavailable", reason: `The Gradle cache holds no ${formatter.missing}.` };
	}
	const java =
		process.env.JAVA_HOME === undefined ? "java" : path.join(process.env.JAVA_HOME, "bin", "java");
	const required = readFileSync(path.join(root, ".java-version"), "utf8").trim();
	const installed = spawnSync(java, ["--version"], { encoding: "utf8" });
	if (Number(/\d+/u.exec(installed.stdout)?.[0] ?? 0) < Number(required)) {
		// An older one takes a new language feature for a syntax error.
		return {
			kind: "unavailable",
			reason: `It needs Java ${required}, and \`${java}\` is not that.`,
		};
	}
	const result = spawnSync(
		java,
		[
			...["api", "code", "file", "main", "parser", "tree", "util"].map(
				(name) => `--add-exports=jdk.compiler/com.sun.tools.javac.${name}=ALL-UNNAMED`,
			),
			"-cp",
			formatter.classPath,
			"com.palantir.javaformat.java.Main",
			"--palantir",
			// Spotless leaves long strings as they are.
			"--skip-reflowing-long-strings",
			...(mode === "check" ? ["--dry-run", "--set-exit-if-changed"] : ["--replace"]),
			...files,
		],
		{ cwd: root, encoding: "utf8", maxBuffer: CAPTURE_LIMIT_BYTES },
	);
	return result.error === undefined
		? formatterVerdict(result)
		: { kind: "unavailable", reason: result.error.message };
}

function main(): void {
	const files = process.argv.slice(2);
	if (files.length === 0) {
		throw new Error("Usage: node scripts/check-java-format.ts <file>...");
	}
	const verdict = formatJava(files, "check");
	if (verdict.kind === "refused") {
		console.error(`The Java format is wrong. Run \`vp run format\`.\n${verdict.report}`);
		process.exitCode = 1;
	} else if (verdict.kind === "unavailable") {
		console.log(`The Java format was not checked here; CI checks it. ${verdict.reason}`);
		process.exitCode = NOT_CHECKED;
	}
}

if (import.meta.main) {
	main();
}
