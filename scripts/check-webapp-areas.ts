/** Routes and integration fixtures compose areas. Shared code cannot import a product area. */
import { readdirSync, readFileSync } from "node:fs";
import path from "node:path";
import { parseSync } from "vite-plus";
// oxlint-disable-next-line import/no-relative-parent-imports -- The web app owns the names of its areas and pattern groups.
import { patternGroups, productAreas } from "../webapp/src/stories/story-groups.ts";
import { asRecord } from "./lib/json.ts";

const SOURCE = "webapp/src";
const TREES = ["areas", "components", "hooks", "integrations", "lib", "runtime"];
const tools = new Set(["github", "gitlab", "slack", "outline", "figma"]);
function breaksIntegrationBoundary(from: string, to: string) {
	if (
		to.startsWith("integrations/") &&
		(from.startsWith("components/") || from.startsWith("lib/"))
	) {
		return true;
	}
	if (!from.startsWith("integrations/")) {
		return false;
	}
	const tool = from.split("/")[1] ?? "";
	const target = to.split("/")[1] ?? "";
	return to.startsWith("integrations/") && tools.has(tool) && tools.has(target) && tool !== target;
}
const layers = new Set([
	"brand",
	"design-system",
	"figma",
	"icons",
	"patterns",
	"practice-vocabulary",
	"ui",
]);
const areas = new Set(productAreas.map(({ id }) => id));

/** Shared components sit in a known layer, and a pattern in a known group. */
function checkLayer(file: string) {
	const [, layer, ...rest] = file.split("/");
	if (layer === undefined || !layers.has(layer) || rest.length === 0) {
		throw new Error(`${SOURCE}/${file}: unknown component layer "${layer ?? ""}".`);
	}
	const group = rest[0] ?? "";
	if (
		layer === "patterns" &&
		(rest.length < 2 || group === "practice-vocabulary" || !Object.hasOwn(patternGroups, group))
	) {
		throw new Error(`${SOURCE}/${file}: unknown pattern group "${group}".`);
	}
}

/** Use the directory as the owner. Each admin feature has its own folder under admin. */
function owner(file: string) {
	const [tree, area, ...rest] = file.split("/");
	if (tree === "components") {
		checkLayer(file);
	}
	if (tree !== "areas") {
		return { area: "base" };
	}
	if (area === undefined || !areas.has(area) || rest.length === 0) {
		throw new Error(`${SOURCE}/${file}: unknown product area "${area ?? ""}".`);
	}
	const folders = rest.slice(0, -1);
	if (folders.length === 0 || folders[0] === "hooks" || folders[0] === "lib") {
		return { area };
	}
	return { area, folder: [area, ...folders.slice(0, folders[0] === "admin" ? 2 : 1)].join("/") };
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
		const { value, type, quasis } = asRecord(node.source, "import source");
		if (type === "TemplateLiteral" && Array.isArray(quasis) && quasis.length === 1) {
			const part = asRecord(quasis[0], "template");
			const { cooked } = asRecord(part.value, "template value");
			if (typeof cooked === "string") {
				return [cooked, ...nested];
			}
		}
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
		...(/\bimport\s*[(/]/u.test(source) ? importCalls(program) : []),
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
	const stem = base.replace(/\.jsx?$/u, "");
	return [base, `${stem}.ts`, `${stem}.tsx`, `${base}/index.ts`, `${base}/index.tsx`].find(
		(candidate) => files.has(candidate),
	);
}

/** Report each back edge with the complete path, including cycles through three or more features. */
function cycles(graph: ReadonlyMap<string, Set<string>>) {
	const visited = new Set<string>();
	const active = new Map<string, number>();
	const found: string[] = [];
	function visit(folder: string) {
		const start = active.get(folder);
		if (start !== undefined) {
			found.push(
				`Circular dependency: ${[...[...active.keys()].slice(start), folder].join(" -> ")}`,
			);
			return;
		}
		if (visited.has(folder)) {
			return;
		}
		visited.add(folder);
		active.set(folder, active.size);
		for (const next of graph.get(folder) ?? []) {
			visit(next);
		}
		active.delete(folder);
	}
	for (const folder of graph.keys()) {
		visit(folder);
	}
	return found;
}

export function measure(root: string) {
	const dir = path.join(root, SOURCE);
	const files = new Set(
		readdirSync(dir, { recursive: true, withFileTypes: true })
			.filter((entry) => entry.isFile())
			.map((entry) =>
				path.relative(dir, path.join(entry.parentPath, entry.name)).split(path.sep).join("/"),
			)
			.filter((file) => TREES.some((tree) => file.startsWith(`${tree}/`))),
	);
	const violations: string[] = [];
	const folders = new Map<string, Set<string>>();
	for (const from of [...files].filter((file) => /\.[cm]?tsx?$/u.test(file)).toSorted()) {
		const importer = owner(from);
		const source = readFileSync(path.join(dir, from), "utf8");
		const targets = new Set(
			specifiersOf(from, source).flatMap((specifier) => resolve(from, specifier, files) ?? []),
		);
		for (const to of targets) {
			if (breaksIntegrationBoundary(from, to)) {
				violations.push(`${from} imports ${to}`);
				continue;
			}
			const imported = owner(to);
			if (imported.area === "base") {
				if (
					from.startsWith("components/ui/") &&
					/^components\/(?:patterns|practice-vocabulary)\//u.test(to) &&
					!/\.(?:test|stories)\.tsx?$/u.test(from)
				) {
					violations.push(`${from} imports ${to}`);
				}
				continue;
			}
			if (importer.area !== imported.area) {
				violations.push(`${from} imports ${to}`);
			} else if (
				importer.folder !== undefined &&
				imported.folder !== undefined &&
				importer.folder !== imported.folder &&
				!/\.(?:test|stories)\.tsx?$/u.test(from)
			) {
				const links = folders.get(importer.folder) ?? new Set<string>();
				links.add(imported.folder);
				folders.set(importer.folder, links);
			}
		}
	}
	return [...violations, ...cycles(folders)];
}

if (import.meta.main) {
	const errors = measure(path.resolve(import.meta.dirname, ".."));
	if (errors.length > 0) {
		console.error(errors.join("\n"));
		console.error(
			"Compose areas in a route. Keep shared code independent of product areas and remove cycles between features.",
		);
		process.exitCode = 1;
	}
}
