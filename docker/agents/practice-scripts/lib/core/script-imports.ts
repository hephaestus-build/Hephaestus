/**
 * What a practice script can import: the names in the toolkit's export map, and nothing else. A
 * workflow package can also import the code files of its own `lib` folder. An
 * export map alone stops a deep import by name, but a relative or an absolute path still reaches any
 * file. The refusal is the error line of a stored script from before this API.
 */
import { readFileSync } from "node:fs";
import { registerHooks } from "node:module";
import path from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

import { z } from "zod";

const manifestSchema = z.object({ exports: z.record(z.string(), z.string()) });
const INSTALL = path.resolve(import.meta.dirname, "../..");
const PACKAGE_NAME = "@hephaestus/practice-scripts";

function publicEntries(): ReadonlyMap<string, string> {
	const manifest: unknown = JSON.parse(readFileSync(path.join(INSTALL, "package.json"), "utf8"));
	const { exports: entries } = manifestSchema.parse(manifest);
	return new Map(
		Object.entries(entries).map(([subpath, file]) => [
			path.posix.join(PACKAGE_NAME, subpath),
			pathToFileURL(path.join(INSTALL, file)).href,
		]),
	);
}

/**
 * The folder that the server stages stored scripts in (`SandboxLayout`, pinned by `SandboxLayoutSyncTest`).
 * The import guard applies only there.
 */
const SCRIPT_FOLDER = "practices";

export const isPracticeScriptPath = (file: string): boolean =>
	path.basename(path.dirname(file)) === SCRIPT_FOLDER;

const isScript = (parentURL: string | undefined) =>
	parentURL?.startsWith("file:") === true && isPracticeScriptPath(fileURLToPath(parentURL));

/** Resolve a stored script's imports through the export map. Other modules resolve as usual. */
export function guardScriptImports(): void {
	guardImports(isScript, "A practice script can import only", "Rewrite the script for this API.");
}

/** The same guard for the workflow package in `root`, which can also import its own `lib/<name>.ts`. */
export function guardWorkflowImports(root: string): void {
	const inside = pathToFileURL(root + path.sep).href;
	const own = pathToFileURL(path.join(root, "lib") + path.sep).href;
	guardImports(
		(parentURL) => parentURL?.startsWith(inside) === true,
		"A workflow package can import only its own lib/<name>.ts,",
		"",
		(specifier, parentURL) => {
			if (!/^\.{1,2}\//u.test(specifier)) {
				return false;
			}
			const { href } = new URL(specifier, parentURL);
			return href.startsWith(own) && /^[^/]+\.ts$/u.test(href.slice(own.length));
		},
	);
}

function guardImports(
	isGuarded: (parentURL: string | undefined) => boolean,
	allowed: string,
	advice: string,
	isOwn: (specifier: string, parentURL: string | undefined) => boolean = () => false,
): void {
	const entries = publicEntries();
	registerHooks({
		resolve(specifier, context, nextResolve) {
			const url = entries.get(specifier);
			if (url !== undefined) {
				return nextResolve(url, context);
			}
			if (!isGuarded(context.parentURL) || isOwn(specifier, context.parentURL)) {
				return nextResolve(specifier, context);
			}
			throw new Error(
				`${allowed} ${[...entries.keys()].join(", ")}, not ${specifier}. ${advice}`.trim(),
			);
		},
	});
}
