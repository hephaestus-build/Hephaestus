// `vp run format` formats Java and the Gradle build scripts only when the change touches one: Spotless
// runs in Gradle, so a change that holds no Java would otherwise start Gradle for nothing.

import { spawnSync } from "node:child_process";
import process from "node:process";

import { changedPaths, parseBase } from "./check-affected.ts";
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

function main(): void {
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
	const result = spawnSync(process.execPath, [repositoryCli(), "run", "format:java"], {
		stdio: "inherit",
	});
	process.exitCode = result.status ?? 1;
}

if (import.meta.main) {
	main();
}
