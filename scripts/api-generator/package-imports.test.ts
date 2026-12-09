import assert from "node:assert/strict";
import { mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import test from "node:test";

import { packageImports, rewriteImports } from "./package-imports.ts";

const ui = new URL("../../packages/ui/src/generated/query/", import.meta.url);

void test("a relative import of the client, the SDK functions and the types names the package", () => {
	const source = [
		'import { client } from "../client.gen.js";',
		'import type { Options } from "../sdk.gen.js";',
		'import { getCurrentUser } from "../../sdk/getCurrentUser.gen.js";',
		'import type { GetCurrentUserData } from "../../types.gen.js";',
	].join("\n");
	assert.equal(
		rewriteImports(source),
		[
			'import { client } from "@tumaet/hephaestus-sdk/generated/client.gen";',
			'import type { Options } from "@tumaet/hephaestus-sdk/generated/sdk.gen";',
			'import { getCurrentUser } from "@tumaet/hephaestus-sdk/generated/sdk/getCurrentUser.gen";',
			'import type { GetCurrentUserData } from "@tumaet/hephaestus-sdk/generated/types.gen";',
		].join("\n"),
	);
});

void test("an import that the query output owns stays as it is", () => {
	const source = [
		'import { queryOptions } from "@tanstack/react-query";',
		'import { createQueryKey } from "../react-query.gen.js";',
		'export * from "./react-query/getCurrentUser.gen.js";',
	].join("\n");
	assert.equal(rewriteImports(source), source);
});

void test("the step keeps only the query modules of its output directory", () => {
	const directory = mkdtempSync(path.join(tmpdir(), "package-imports-"));
	try {
		for (const file of ["client.gen.ts", "sdk.gen.ts", "core/params.gen.ts"]) {
			mkdirSync(path.dirname(path.join(directory, file)), { recursive: true });
			writeFileSync(path.join(directory, file), "export {};\n");
		}
		mkdirSync(path.join(directory, "@tanstack/react-query"), { recursive: true });
		writeFileSync(
			path.join(directory, "@tanstack/react-query/a.gen.ts"),
			'import { client } from "../../client.gen.js";\n',
		);
		packageImports(directory);
		assert.deepEqual(readdirSync(directory), ["@tanstack"]);
		assert.equal(
			readFileSync(path.join(directory, "@tanstack/react-query/a.gen.ts"), "utf8"),
			'import { client } from "@tumaet/hephaestus-sdk/generated/client.gen";\n',
		);
	} finally {
		rmSync(directory, { recursive: true, force: true });
	}
});

void test("a directory without query output is left as it is", () => {
	const directory = mkdtempSync(path.join(tmpdir(), "package-imports-"));
	try {
		writeFileSync(path.join(directory, "notes.txt"), "keep me\n");
		assert.throws(() => packageImports(directory), /has no @tanstack output/u);
		assert.deepEqual(readdirSync(directory), ["notes.txt"]);
	} finally {
		rmSync(directory, { recursive: true, force: true });
	}
});

void test("the generated query output holds only query modules, and each import resolves in a package", () => {
	assert.deepEqual(readdirSync(ui), ["@tanstack"]);
	const imports = new Set<string>();
	for (const file of readdirSync(ui, { recursive: true, encoding: "utf8" })) {
		if (!file.endsWith(".ts")) {
			continue;
		}
		const source = readFileSync(new URL(file, ui), "utf8");
		for (const match of source.matchAll(/\bfrom ["'](?<specifier>[^"']+)["']/gu)) {
			imports.add(match.groups?.specifier ?? "");
		}
	}
	const outside = [...imports].filter(
		(specifier) =>
			specifier.startsWith(".") &&
			!/^\.{1,2}\/(?:react-query(?:\/[\w$]+\.gen)?\.js|react-query\.gen\.js)$/u.test(specifier),
	);
	assert.deepEqual(outside, []);
	assert.ok([...imports].some((specifier) => specifier.startsWith("@tumaet/hephaestus-sdk/")));
});
