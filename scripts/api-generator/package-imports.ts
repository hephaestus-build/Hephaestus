/**
 * Points the generated query modules at `@tumaet/hephaestus-sdk`.
 *
 * Hey API writes the TanStack Query factories beside the SDK functions, the types and the client that
 * they import, so the `query` output of `api.config.ts` comes with its own copy of all four. This step
 * runs after the generator. It rewrites each relative import of those files to the package that owns
 * them, and deletes the copies: one home for each generated fact (ADR 0183).
 *
 * Usage: `node package-imports.ts <output directory>`.
 */
import { existsSync, readdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import path from "node:path";

export const SDK_PACKAGE = "@tumaet/hephaestus-sdk";

/** The one directory of the output that is not a copy: the query factories. */
export const KEPT_DIRECTORY = "@tanstack";

// `../client.gen.js`, `../../sdk.gen.js`, `../../types.gen.js` and `../../sdk/<operation>.gen.js`.
const SDK_IMPORT =
	/(?<quote>["'])(?:\.\.\/)+(?<module>(?:client|sdk|types)\.gen|sdk\/[\w$]+\.gen)\.js\k<quote>/gu;

export function rewriteImports(source: string): string {
	return source.replaceAll(
		SDK_IMPORT,
		(_match, quote: string, module: string) => `${quote}${SDK_PACKAGE}/generated/${module}${quote}`,
	);
}

/**
 * Rewrites every module under `@tanstack` and deletes everything else in the output. A directory
 * without that output is not the generator's, so nothing in it is deleted.
 */
export function packageImports(directory: string): void {
	const kept = path.join(directory, KEPT_DIRECTORY);
	if (!existsSync(kept)) {
		throw new Error(`${directory} has no ${KEPT_DIRECTORY} output, so nothing was deleted`);
	}
	for (const entry of readdirSync(directory, { withFileTypes: true })) {
		if (entry.name !== KEPT_DIRECTORY) {
			rmSync(path.join(directory, entry.name), { recursive: true, force: true });
		}
	}
	for (const file of readdirSync(kept, { recursive: true, encoding: "utf8" })) {
		if (file.endsWith(".ts")) {
			const target = path.join(kept, file);
			writeFileSync(target, rewriteImports(readFileSync(target, "utf8")));
		}
	}
}

if (import.meta.main) {
	const directory = process.argv[2];
	if (directory === undefined) {
		throw new Error("package-imports.ts needs the output directory");
	}
	packageImports(directory);
}
