// `vp run format` formats Java and the Gradle build scripts only when the change touches one. Java files go straight to
// the formatter that Spotless pins. Spotless, in Gradle, formats the rest, and Java where that formatter cannot run.
// With `--check`, it names the changed Java files with a wrong format and starts no Gradle. CI does this first and
// runs Spotless on every file later, so what this cannot check is a notice, not a failure.

import { spawnSync } from "node:child_process";
import { existsSync } from "node:fs";
import process from "node:process";

import { changedPaths, parseBase } from "./check-affected.ts";
import { formatJava, isFormattedJava } from "./check-java-format.ts";
import { repositoryCli } from "./lib/process.ts";

/**
 * Whether Spotless could rewrite a file for these paths: a Java source, a Gradle build script, the version
 * catalog that pins the formatters, or the buildscript lock that pins Spotless's resolved classpath
 * (server/build.gradle.kts, server/application/build.gradle.kts).
 */
export function touchesJavaFormat(paths: readonly string[]): boolean {
	return paths.some(
		(file) =>
			file.endsWith(".java") ||
			file.endsWith(".gradle.kts") ||
			file === "server/gradle/libs.versions.toml" ||
			file === "server/buildscript-gradle.lockfile",
	);
}

function notChecked(reason: string): void {
	// One line, because a line feed ends the workflow command.
	console.log(
		`::notice::Spotless alone checks the Java format in this run. ${reason.replaceAll(/\s*\n\s*/gu, " ")}`,
	);
}

function check(args: string[]): void {
	const base = parseBase(args);
	let paths: string[];
	try {
		paths = changedPaths(base);
	} catch (error) {
		notChecked(
			`The changed paths are unknown. ${error instanceof Error ? error.message : String(error)}`,
		);
		return;
	}
	const files = paths.filter((file) => isFormattedJava(file) && existsSync(file));
	const verdict = files.length === 0 ? undefined : formatJava(files, "check");
	if (verdict?.kind === "refused") {
		console.error(`The Java format is wrong. Run \`vp run format\`.\n${verdict.report}`);
		process.exitCode = 1;
	} else if (verdict?.kind === "unavailable") {
		notChecked(verdict.reason);
	} else {
		console.log(`The format of ${files.length} changed Java files is right.`);
	}
}

function main(): void {
	const [mode, ...rest] = process.argv.slice(2);
	if (mode === "--check") {
		check(rest);
		return;
	}
	let paths: string[] | undefined;
	try {
		paths = changedPaths(parseBase(process.argv.slice(2)));
	} catch (error) {
		// Without a base there is no range to judge, so format as `format:java` would.
		console.log(
			`format:java runs: the changed paths are unknown. ${error instanceof Error ? error.message : String(error)}`,
		);
	}
	if (paths !== undefined && !touchesJavaFormat(paths)) {
		console.log("format:java skipped: the change touches no Java or Gradle file.");
		return;
	}
	if (paths !== undefined && !touchesJavaFormat(paths.filter((file) => !isFormattedJava(file)))) {
		const files = paths.filter((file) => isFormattedJava(file) && existsSync(file));
		const verdict = files.length === 0 ? undefined : formatJava(files, "write");
		if (verdict === undefined || verdict.kind === "formatted") {
			console.log(`format:java formatted ${files.length} changed Java files, without Gradle.`);
			return;
		}
		if (verdict.kind === "refused") {
			console.error(verdict.report);
			process.exitCode = 1;
			return;
		}
		console.log(`format:java runs in Gradle. ${verdict.reason}`);
	}
	const result = spawnSync(process.execPath, [repositoryCli(), "run", "format:java"], {
		stdio: "inherit",
	});
	process.exitCode = result.status ?? 1;
}

if (import.meta.main) {
	main();
}
