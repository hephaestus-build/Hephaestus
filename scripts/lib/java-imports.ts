import { execFileSync } from "node:child_process";
import { existsSync, readFileSync } from "node:fs";
import path from "node:path";
import { environmentWithoutGitRepository } from "./git-environment.ts";
import { readObjects } from "./git-objects.ts";
import { moduleGraph } from "./module-graph.ts";
import { CAPTURE_LIMIT_BYTES } from "./process.ts";

export const MODULE_MAP = "architecture/modules.tsv";
const sources = "server/application/src";
const base = "de/tum/cit/aet/hephaestus/";
const main = `${sources}/main/java/${base}`;
const tests = `${sources}/test/java/${base}`;
const roots = [main, tests];

// javac folds even an imported static constant into its caller. The class dependency is then
// absent from ArchUnit. A qualified reference can spell the same use without an import.
function references(source: string) {
	const code = source
		.replaceAll(/\\u+(?<hex>[\da-fA-F]{4})/gu, (_, hex: string) =>
			String.fromCodePoint(Number.parseInt(hex, 16)),
		)
		.replaceAll(
			/"""[\s\S]*?"""|"(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])*'|\/\*[\s\S]*?\*\/|\/\/[^\n]*/gu,
			" ",
		)
		.replaceAll(/\s*\.\s*/gu, ".");
	return new Set(
		[...code.matchAll(/\bde\.tum\.cit\.aet\.hephaestus\.(?<name>(?:[a-z]\w*\.)+[A-Z]\w*)\b/gu)].map(
			(match) => match.groups?.name ?? "",
		),
	);
}

type Graph = ReturnType<typeof moduleGraph>;

function forbidden(graph: Graph, from: string, to: string) {
	return graph.get(from)?.has(to) !== true;
}

function refused(graph: Graph, from: string, to: string) {
	const [owner = "", part = "", tool = "", step = ""] = from.split("/");
	const [other = "", target = "", adapter = "", operation = ""] = to.split(".");
	if (!graph.has(other)) {
		return false;
	}
	if (owner !== other) {
		return forbidden(graph, owner, other);
	}
	if (owner === "context" && target === "integrations" && adapter) {
		if (part !== "integrations") {
			return true;
		}
		if (tool !== adapter) {
			return forbidden(graph, `context/integrations/${tool}`, `context/integrations/${adapter}`);
		}
		return (
			step !== "declaration" &&
			step !== operation &&
			forbidden(graph, `context/${step}`, `context/${operation}`)
		);
	}
	if (part === target || /^[A-Z]/u.test(target)) {
		return false;
	}
	return forbidden(graph, `${owner}/${part}`, `${owner}/${target}`);
}

/** Compare source and target by identity, including in tests. No directory grants permission to add a file. */
export function javaChanges(
	graph: Graph,
	file: string,
	source: string,
	previous: string | undefined,
	folders: ReadonlySet<string>,
	oldFile = file,
	renamed: ReadonlyMap<string, string> = new Map(),
	oldGraph = graph,
) {
	const root = roots.find((prefix) => file.startsWith(prefix));
	if (root === undefined || !file.endsWith(".java")) {
		return [];
	}
	const relative = file.slice(root.length);
	const [owner = "", part = ""] = relative.split("/");
	const folder = `${owner}/${part}`;
	if (
		(previous === undefined || !oldFile.startsWith(`${root}${folder}/`)) &&
		folders.has(`folder ${folder}`)
	) {
		return [`${file}: move this class to a declared part`];
	}
	if (!graph.has(folder) && !folders.has(`folder ${folder}`)) {
		return [];
	}
	const old = references(previous ?? "");
	return [...references(source)]
		.filter((target) => {
			const prior = renamed.get(target) ?? target;
			return (
				refused(graph, relative, target) &&
				(!old.has(prior) || !refused(oldGraph, oldFile.slice(root.length), prior))
			);
		})
		.map((target) => `${file} cannot use ${target}`);
}

function javaFiles(cwd: string, start: string, end?: string) {
	const diff = execFileSync(
		"git",
		[
			"diff",
			"--name-status",
			"--find-renames",
			// Above its limit, Git reports a renamed file as new, and each of its old uses would count as added.
			"-l0",
			end === undefined ? "--diff-filter=AMR" : "--diff-filter=R",
			start,
			...(end === undefined ? [] : [end]),
			"--",
			...roots,
		],
		{
			cwd,
			encoding: "utf8",
			env: environmentWithoutGitRepository(),
			maxBuffer: CAPTURE_LIMIT_BYTES,
		},
	);
	return diff.split("\n").flatMap((line) => {
		const [kind, before = "", file = before] = line.split("\t");
		if (!file.endsWith(".java")) {
			return [];
		}
		const sameTree = roots.some((root) => file.startsWith(root) && before.startsWith(root));
		return [
			{
				file,
				oldFile: kind === "A" || !sameTree || !before.endsWith(".java") ? undefined : before,
			},
		];
	});
}

function movedTypes(files: ReturnType<typeof javaFiles>, root: string) {
	const qualifiedName = (file: string) =>
		file.slice(root.length, -".java".length).replaceAll("/", ".");
	const renamed = new Map<string, string>();
	for (const { file, oldFile } of files) {
		if (file.startsWith(root) && oldFile !== undefined && file !== oldFile) {
			renamed.set(qualifiedName(file), qualifiedName(oldFile));
		}
	}
	return renamed;
}

export function javaRenames(cwd: string, start: string, end?: string) {
	return movedTypes(javaFiles(cwd, start, end), main);
}

export function changedJava(cwd: string, start: string, folders: ReadonlySet<string>) {
	const git = (...args: string[]) =>
		execFileSync("git", args, {
			cwd,
			encoding: "utf8",
			env: environmentWithoutGitRepository(),
			maxBuffer: CAPTURE_LIMIT_BYTES,
		}).trimEnd();
	if (!existsSync(path.join(cwd, MODULE_MAP))) {
		return [];
	}
	const graph = moduleGraph(readFileSync(path.join(cwd, MODULE_MAP), "utf8"));
	const files = javaFiles(cwd, start);
	const productionMoves = movedTypes(files, main);
	const testMoves = new Map([...productionMoves, ...movedTypes(files, tests)]);
	const oldGraph = files.some(({ file, oldFile }) => oldFile !== undefined && file !== oldFile)
		? moduleGraph(git("show", `${start}:${MODULE_MAP}`))
		: graph;
	const added = git("ls-files", "--others", "--exclude-standard", "--", ...roots);
	for (const file of added.split("\n")) {
		if (file.endsWith(".java")) {
			files.push({ file, oldFile: undefined });
		}
	}
	const previous = readObjects(
		cwd,
		files.flatMap(({ oldFile }) => (oldFile === undefined ? [] : [`${start}:${oldFile}`])),
	);
	function original(oldFile: string) {
		const source = previous.get(`${start}:${oldFile}`);
		if (source === undefined) {
			throw new Error(`${oldFile}: Git cannot read it at ${start}.`);
		}
		return source;
	}
	return files.flatMap(({ file, oldFile }) =>
		javaChanges(
			graph,
			file,
			readFileSync(path.join(cwd, file), "utf8"),
			oldFile === undefined ? undefined : original(oldFile),
			folders,
			oldFile,
			file.startsWith(tests) ? testMoves : productionMoves,
			oldGraph,
		),
	);
}
