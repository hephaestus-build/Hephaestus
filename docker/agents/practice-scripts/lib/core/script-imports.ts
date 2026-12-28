/**
 * What a workflow package can import: the names in the toolkit's export map, and the code files of its
 * own `lib` folder. An export map alone stops a deep import by name, but a relative or an absolute path
 * still reaches any file.
 */
import { readFileSync } from "node:fs";
import { registerHooks } from "node:module";
import path from "node:path";
import { pathToFileURL } from "node:url";

import { z } from "zod";

const manifestSchema = z.object({ exports: z.record(z.string(), z.string()) });
const INSTALL = path.resolve(import.meta.dirname, "../..");
const PACKAGE_NAME = "@hephaestus/workflow";

/** The file of each name in the toolkit's export map. */
export function publicEntries(): ReadonlyMap<string, string> {
	const manifest: unknown = JSON.parse(readFileSync(path.join(INSTALL, "package.json"), "utf8"));
	const { exports: entries } = manifestSchema.parse(manifest);
	return new Map(
		Object.entries(entries).map(([subpath, file]) => [
			path.posix.join(PACKAGE_NAME, subpath),
			pathToFileURL(path.join(INSTALL, file)).href,
		]),
	);
}

/** The addresses of a package's files. No file system answers them, so nothing outside the package can. */
const WORKFLOW = "workflow:///";
/** The address of a program of the package: `workflow.ts`, or the file of a child workflow. */
export const workflowFile = (file = "workflow.ts"): string => `${WORKFLOW}${file}`;

/**
 * Resolves the imports of a package through the export map and its own `lib/<name>.ts`. Its files come from `code`: a
 * session in the same sandbox can write to the folder they were staged in.
 */
export function guardWorkflowImports(
	code: Readonly<Record<string, string>>,
	root: boolean,
	entry: string,
	run = false,
): void {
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
	const own = new URL(".", workflowFile(entry)).href;
	const nested = /^workflows\/[\w-]+\//u;
	const isOwn = (specifier: string, parentURL: string) => {
		if (!/^\.{1,2}\//u.test(specifier)) {
			return false;
		}
		const url = new URL(specifier, parentURL).href;
		const namespace = nested.exec(parentURL.slice(own.length))?.[0] ?? "";
		return (
			!run &&
			url.startsWith(own + namespace) &&
			!url.startsWith(`${own}${namespace}workflows/`) &&
			files.has(url) &&
			url.endsWith(".ts")
		);
	};
	const entries = run ? new Map<string, string>() : new Map(publicEntries());
	if (!root) {
		entries.delete(`${PACKAGE_NAME}/review`);
	}

	registerHooks({
		resolve(specifier, context, nextResolve) {
			const url = entries.get(specifier);
			if (url !== undefined) {
				return nextResolve(url, context);
			}
			const { parentURL } = context;
			if (parentURL?.startsWith(WORKFLOW) !== true || isOwn(specifier, parentURL)) {
				return nextResolve(specifier, context);
			}
			throw new Error(
				`A workflow package can import only files of its own folder, ${[...entries.keys()].join(", ")}, not ${specifier}.`,
			);
		},
	});
}
