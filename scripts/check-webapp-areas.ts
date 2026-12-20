/**
 * The webapp has areas that follow what a person does. An area imports only itself and the shared base, the shared
 * base imports no area. Routes combine areas, and so do `src/test`, `src/mocks` and `src/stories`: they are not read.
 *
 * `webapp-areas.json` names the areas and assigns what still lives in `src/components`, `src/hooks` and `src/lib`; a
 * file under `src/areas/<area>/` needs no entry. The rest is the shared base, with `src/runtime`. An id names the two
 * modules without their paths, so moving a file changes no id.
 */
import { readdirSync, readFileSync } from "node:fs";
import path from "node:path";

import { parseSync } from "vite-plus";

import { baselineIds, checkDebtRatchet } from "./lib/debt-ratchet.ts";
import { asRecord, asStringArray, readJsonFileSync } from "./lib/json.ts";
import { inAreaDebt } from "./lib/webapp-area-paths.ts";

const SOURCE = "webapp/src";
const TREES = ["areas", "components", "hooks", "lib", "runtime"] as const;
const BASE = "base";
const BASELINE = "scripts/baselines/webapp-areas.json";

export interface Table {
	/** Every name at the top of the table. An area that has moved completely has no entries left. */
	readonly areas: ReadonlySet<string>;
	/** `hooks/use-scans` or `components/admin/usage` to its area. */
	readonly entries: ReadonlyMap<string, string>;
}

interface Place {
	readonly area: string;
	/** The component folder, the same before and after the move. Hooks and helpers have none. */
	readonly folder: string | undefined;
}

export function readTable(source: unknown, file: string): Table {
	const areas = asRecord(source, file);
	const entries = new Map<string, string>();
	for (const [area, kinds] of Object.entries(areas)) {
		for (const [kind, names] of Object.entries(asRecord(kinds, `${file} ${area}`))) {
			for (const name of asStringArray(names, `${file} ${area}.${kind}`)) {
				const key = `${kind}/${name}`;
				if (entries.has(key)) {
					throw new Error(`${file}: ${key} has two areas.`);
				}
				entries.set(key, area);
			}
		}
	}
	return { areas: new Set(Object.keys(areas)), entries };
}

const stem = (file: string) => path.posix.basename(file).replace(/\.(?:tsx?|json)$/u, "");

const folderOf = (segments: readonly string[]) =>
	segments.slice(0, segments[0] === "admin" ? 2 : 1).join("/");

/** The area of a file, relative to `webapp/src`. */
function placeOf(file: string, table: Table, used: Set<string>): Place {
	const [tree = "", ...rest] = file.split("/");
	const directories = rest.slice(0, -1);
	if (tree === "areas") {
		const [area = "", ...inside] = directories;
		if (area === BASE || !table.areas.has(area)) {
			throw new Error(`${SOURCE}/${file}: scripts/webapp-areas.json has no area "${area}".`);
		}
		const isComponent = inside[0] !== "hooks" && inside[0] !== "lib";
		return { area, folder: isComponent ? folderOf(inside) : undefined };
	}
	const isComponent = tree === "components";
	const key = isComponent
		? `components/${folderOf(directories)}`
		: `${tree}/${[...directories, stem(file).replace(/\.(?:test|stories)$/u, "")].join("/")}`;
	const area = table.entries.get(key);
	if (area === undefined && isComponent) {
		throw new Error(`${SOURCE}/${file}: add ${key} to an area in scripts/webapp-areas.json.`);
	}
	used.add(key);
	return { area: area ?? BASE, folder: isComponent ? folderOf(directories) : undefined };
}

/** The literal names in `import("…")` and `import("…").Type`. The parser's import record leaves out the types. */
function importCalls(node: unknown): string[] {
	if (Array.isArray(node)) {
		return node.flatMap(importCalls);
	}
	if (typeof node !== "object" || node === null) {
		return [];
	}
	const nested = Object.values(node).flatMap(importCalls);
	if (
		"type" in node &&
		(node.type === "ImportExpression" || node.type === "TSImportType") &&
		"source" in node
	) {
		const { value } = asRecord(node.source, "import source");
		return typeof value === "string" ? [value, ...nested] : nested;
	}
	return nested;
}

/** Every module that a file imports, with type-only imports, re-exports, lazy imports and `import("…").Type`. */
function specifiersOf(file: string, source: string): string[] {
	const { program, module, errors } = parseSync(file, source);
	if (errors.length > 0) {
		throw new Error(`${file}: ${errors[0]?.message ?? "cannot be parsed"}`);
	}
	return [
		...module.staticImports.map((entry) => entry.moduleRequest.value),
		...module.staticExports.flatMap((statement) =>
			statement.entries.flatMap((entry) => entry.moduleRequest?.value ?? []),
		),
		...(source.includes("import(") ? importCalls(program) : []),
	];
}

function resolve(from: string, specifier: string, files: ReadonlySet<string>): string | undefined {
	// Vite's `?raw`, `?url` and `?inline` name the same file.
	const name = specifier.replace(/\?.*$/u, "");
	let base: string;
	if (name.startsWith("@/")) {
		base = name.slice(2);
	} else if (name.startsWith(".")) {
		base = path.posix.join(path.posix.dirname(from), name);
	} else {
		return undefined;
	}
	return [base, `${base}.ts`, `${base}.tsx`].find((candidate) => files.has(candidate));
}

/** Each import that breaks the rules, and each pair of folders inside an area that import each other, by its id. */
export function measure(root: string, table: Table): ReadonlyMap<string, string> {
	const files = new Set(
		readdirSync(path.join(root, SOURCE), { recursive: true, withFileTypes: true })
			.filter((entry) => entry.isFile())
			.map((entry) =>
				path
					.relative(path.join(root, SOURCE), path.join(entry.parentPath, entry.name))
					.split(path.sep)
					.join("/"),
			)
			.filter((file) => TREES.some((tree) => file.startsWith(`${tree}/`))),
	);
	const used = new Set<string>();
	// A style sheet or image has a place only once a file imports it, so a stray file such as `.DS_Store` needs none.
	const places = new Map(
		[...files]
			.filter((file) => /\.(?:tsx?|json)$/u.test(file))
			.map((file) => [file, placeOf(file, table, used)]),
	);

	const debt = new Map<string, string>();
	const folders = new Map<string, readonly [area: string, from: string, to: string]>();
	for (const from of [...files].filter((file) => /\.tsx?$/u.test(file)).toSorted()) {
		const source = readFileSync(path.join(root, SOURCE, from), "utf8");
		const targets = new Set(
			specifiersOf(from, source).flatMap((specifier) => resolve(from, specifier, files) ?? []),
		);
		const importer = places.get(from);
		for (const to of targets) {
			const imported = places.get(to) ?? placeOf(to, table, used);
			if (importer === undefined || imported.area === BASE) {
				continue;
			}
			if (importer.area !== imported.area) {
				const name = `${importer.area}>${imported.area}:${stem(from)}>${stem(to)}`;
				// Two modules can share a name: the second import between the same names is its own debt.
				let id = name;
				for (let count = 2; debt.has(id); count += 1) {
					id = `${name}#${count}`;
				}
				debt.set(id, `${from} imports ${to}`);
			} else if (
				importer.folder !== undefined &&
				imported.folder !== undefined &&
				importer.folder !== imported.folder &&
				!/\.(?:test|stories)\.tsx?$/u.test(from)
			) {
				const link = [importer.area, importer.folder, imported.folder] as const;
				folders.set(link.join(">"), link);
			}
		}
	}
	for (const key of table.entries.keys()) {
		if (!used.has(key)) {
			throw new Error(`scripts/webapp-areas.json: ${key} matches no file. Delete the entry.`);
		}
	}
	for (const [area, from, to] of folders.values()) {
		if (from < to && folders.has([area, to, from].join(">"))) {
			debt.set(`${area}:${from}<>${to}`, `${from} and ${to} import each other`);
		}
	}
	return new Map([...debt].toSorted(([a], [b]) => (a < b ? -1 : 1)));
}

if (import.meta.main) {
	const root = path.resolve(import.meta.dirname, "..");
	const table = readTable(
		readJsonFileSync(path.join(root, "scripts/webapp-areas.json")),
		"scripts/webapp-areas.json",
	);
	const found = measure(root, table);
	if (process.argv.includes("--list")) {
		console.log([...found.keys()].join("\n"));
	} else {
		const known = baselineIds(readFileSync(path.join(root, BASELINE), "utf8"), BASELINE);
		const added = [...found].filter(([id]) => !known.includes(id));
		for (const [, imports] of added) {
			console.error(`New debt in ${SOURCE}: ${imports}.`);
		}
		if (added.length > 0) {
			console.error(
				"An area imports only itself and the shared base. Pass the part in from a route, or move it to the shared base.",
			);
		}
		checkDebtRatchet([...found.keys()], BASELINE, root, inAreaDebt);
	}
}
