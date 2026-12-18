import { globSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import path from "node:path";

import { run } from "./lib/process.ts";
import { application, type Move, projectPath, recipe, type Sources } from "./verticals/plan.ts";

// A source-only Maven project keeps the plugin out of the server build. Only
// planned external files enter it. Migration resources never enter it.
export async function rewrite(files: Sources, move: Move) {
	mkdirSync(".context", { recursive: true });
	const cwd = mkdtempSync(path.resolve(".context", "vertical-"));
	try {
		// The plugin resolves generated paths against the nearest repository root.
		mkdirSync(path.join(cwd, ".git"));
		const result = new Map<string, string>();
		for (const [file, body] of files) {
			if (!file.endsWith(".java") && !move.names.edits.has(file)) {
				result.set(file, body);
				continue;
			}
			const copy = path.join(cwd, projectPath(file));
			mkdirSync(path.dirname(copy), { recursive: true });
			writeFileSync(copy, body);
		}
		// Attribute production and test sources in the same parser pass. A
		// separate test pass cannot resolve split types without compiled classes.
		writeFileSync(
			path.join(cwd, "pom.xml"),
			`<project xmlns="http://maven.apache.org/POM/4.0.0">
 <modelVersion>4.0.0</modelVersion>
 <groupId>build.hephaestus</groupId><artifactId>move</artifactId><version>1</version>
 <build><sourceDirectory>src</sourceDirectory><testSourceDirectory>no-separate-tests</testSourceDirectory></build>
 <properties><maven.compiler.release>25</maven.compiler.release><project.build.sourceEncoding>UTF-8</project.build.sourceEncoding></properties>
</project>`,
		);
		writeFileSync(path.join(cwd, "rewrite.yml"), recipe(move));
		await run(
			"mvn",
			[
				"-B",
				"-ntp",
				"org.openrewrite.maven:rewrite-maven-plugin:6.46.1:runNoFork",
				`-Drewrite.activeRecipes=build.hephaestus.Move.${move.owner}`,
				"-Drewrite.failOnInvalidActiveRecipes=true",
				"-DskipMavenParsing=true",
				"-Drewrite.additionalPlainTextMasks=**/*.mdx,**/*.factories",
			],
			{ cwd },
		);
		for (const file of globSync("src/**/*.java", { cwd })) {
			result.set(
				application + file.replaceAll("\\", "/"),
				readFileSync(path.join(cwd, file), "utf8"),
			);
		}
		for (const file of move.external) {
			result.set(file, readFileSync(path.join(cwd, projectPath(file)), "utf8"));
		}
		return result;
	} finally {
		rmSync(cwd, { recursive: true, force: true });
	}
}
