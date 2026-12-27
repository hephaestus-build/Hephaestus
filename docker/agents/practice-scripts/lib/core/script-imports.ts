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

/** The addresses of a package's files. No file system answers them, so nothing outside the package can. */
const WORKFLOW = "workflow:///";
export const WORKFLOW_ENTRY = `${WORKFLOW}workflow.ts`;

/**
 * The same guard for a workflow package, which can also import its own `lib/<name>.ts`. Its files come from `code`: a
 * session in the same sandbox can write to the folder they were staged in.
 */
export function guardWorkflowImports(code: Readonly<Record<string, string>>): void {
	const files = new Map(Object.entries(code).map(([file, text]) => [WORKFLOW + file, text]));
	// The hook that is registered last runs first, so this one sees only what the guard lets through.
	registerHooks({
		resolve(specifier, context, nextResolve) {
			const base = context.parentURL?.startsWith(WORKFLOW) === true ? context.parentURL : undefined;
			const url = URL.parse(specifier, base)?.href;
			if (url?.startsWith(WORKFLOW) !== true) {
				return nextResolve(specifier, context);
			}
			if (!files.has(url)) {
				throw new Error(`The workflow package has no file ${url.slice(WORKFLOW.length)}`);
			}
			return { url, format: "module-typescript", shortCircuit: true };
		},
		load(url, context, nextLoad) {
			const source = files.get(url);
			return source === undefined
				? nextLoad(url, context)
				: { format: "module-typescript", source, shortCircuit: true };
		},
	});
	const own = `${WORKFLOW}lib/`;
	guardImports(
		(parentURL) => parentURL?.startsWith(WORKFLOW) === true,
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
