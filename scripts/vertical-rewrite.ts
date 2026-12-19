import { globSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import path from "node:path";

import { run } from "./lib/process.ts";
import { headerRecipe, sortImports } from "./verticals/headers.ts";
import { repositoryPath } from "./verticals/paths.ts";
import { application, type Move, projectPath, recipe, type Sources } from "./verticals/plan.ts";
import { javadocLinks } from "./verticals/references.ts";

// A source-only Maven project keeps the plugin out of the server build. Only
// planned external files enter it. Migration resources never enter it.
async function apply(files: Sources, move: Move, yaml: string, includeResources: boolean) {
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
		writeFileSync(path.join(cwd, "rewrite.yml"), yaml);
		await run(
			"mvn",
			[
				"-B",
				"-ntp",
				"org.openrewrite.maven:rewrite-maven-plugin:6.46.1:runNoFork",
				`-Drewrite.activeRecipes=build.hephaestus.Move.${move.owner}`,
				"-Drewrite.failOnInvalidActiveRecipes=true",
				"-DskipMavenParsing=true",
				"-Drewrite.additionalPlainTextMasks=**/*.mdx,**/*.factories,**/*.txt",
			],
			{ cwd },
		);
		for (const file of globSync("src/**/*.java", { cwd })) {
			result.set(application + repositoryPath(file), readFileSync(path.join(cwd, file), "utf8"));
		}
		for (const file of includeResources ? move.external : []) {
			result.set(file, readFileSync(path.join(cwd, projectPath(file)), "utf8"));
		}
		return result;
	} finally {
		rmSync(cwd, { recursive: true, force: true });
	}
}

export async function rewrite(files: Sources, move: Move) {
	const result = await apply(files, move, recipe(move), true);
	const complete = await completeHeaders(result, move, files);
	return new Map(
		[...complete].map(([file, body]) => [file, file.endsWith(".java") ? sortImports(body) : body]),
	);
}

export async function completeHeaders(result: Map<string, string>, move: Move, before: Sources) {
	const headers = headerRecipe(result, move, before);
	if (headers.sources.size > 0) {
		const changes = await apply(headers.sources, move, headers.yaml, false);
		for (const file of headers.sources.keys()) {
			result.delete(file);
		}
		for (const [file, body] of changes) {
			result.set(file, body);
		}
	}
	for (const [file, body] of result) {
		if (file.endsWith(".java")) {
			result.set(file, javadocLinks(body, move.types));
		}
	}
	return result;
}
