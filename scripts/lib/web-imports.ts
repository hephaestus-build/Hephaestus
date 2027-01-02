import { existsSync, readFileSync, readdirSync } from "node:fs";
import path from "node:path";
import { parse } from "jsonc-parser";
import { type ESTree, type parseSync, Visitor } from "vite-plus";
import { z } from "zod";

export const webSource = "webapp/src";
const roots = [webSource, "extension/src", "runtime/src", "runtime/test"];
const config = z.object({
	compilerOptions: z.object({ paths: z.record(z.string(), z.tuple([z.string()])).optional() }),
});

function aliases(project: string) {
	const folder = path.resolve(import.meta.dirname, "../..", project);
	const { paths } = config.parse(
		parse(readFileSync(path.join(folder, "tsconfig.json"), "utf8")),
	).compilerOptions;
	const { imports } = z
		.object({ imports: z.record(z.string(), z.string()).optional() })
		.parse(JSON.parse(readFileSync(path.join(folder, "package.json"), "utf8")));
	return [
		...Object.entries(paths ?? {}).map(([name, [target]]) => [name, target] as const),
		...Object.entries(imports ?? {}),
	].toSorted(([a], [b]) => b.length - a.length);
}

const projects = new Map(
	["webapp", "extension", "runtime"].map((project) => [project, aliases(project)]),
);

export function sourceFiles(root: string) {
	const dir = path.join(root, webSource);
	const files = new Set<string>();
	for (const source of roots) {
		const folder = path.join(root, source);
		if (!existsSync(folder)) {
			continue;
		}
		for (const file of readdirSync(folder, { recursive: true, withFileTypes: true })) {
			if (file.isFile()) {
				files.add(
					path.relative(dir, path.join(file.parentPath, file.name)).split(path.sep).join("/"),
				);
			}
		}
	}
	return files;
}

function localTarget(from: string, request: string) {
	const name = request.replace(/\?.*$/u, "");
	if (name.startsWith(".")) {
		return path.posix.join(path.posix.dirname(from), name);
	}
	const project =
		/^(?:\.\.\/){2}(?<project>extension|runtime)\//u.exec(from)?.groups?.project ?? "webapp";
	const folder = path.posix.relative(webSource, project);
	if (name.startsWith("/src/")) {
		return path.posix.join(folder, name);
	}
	const patterns = projects.get(project) ?? [];
	for (const [pattern, target] of patterns) {
		const [prefix = "", suffix] = pattern.split("*");
		if (
			suffix === undefined ? pattern === name : name.startsWith(prefix) && name.endsWith(suffix)
		) {
			const capture = name.slice(prefix.length, name.length - (suffix?.length ?? 0));
			return path.posix.join(folder, target.replace("*", capture));
		}
	}
	return null;
}

/** All imports use paths relative to webapp/src, also when the extension imports a web component. */
export function resolveImport(from: string, request: string, files: ReadonlySet<string>) {
	const target = localTarget(from, request);
	if (target === null) {
		return;
	}
	const base = path.posix.relative(`/${webSource}`, path.posix.join(`/${webSource}`, target));
	const stem = base.replace(/\.jsx?$/u, "");
	for (const candidate of [
		base,
		`${stem}.ts`,
		`${stem}.d.ts`,
		`${stem}.tsx`,
		`${base}/index.ts`,
		`${base}/index.tsx`,
		base.replace(/\.mjs$/u, ".mts"),
		base.replace(/\.cjs$/u, ".cts"),
	]) {
		if (files.has(candidate)) {
			return candidate;
		}
	}
	// Asset aliases can leave the source roots. A relative path back into src still needs to resolve.
	const repoPath = path.posix.join(webSource, base);
	return roots.some((root) => repoPath.startsWith(`${root}/`)) ? null : undefined;
}

export function requests(parsed: ReturnType<typeof parseSync>, sourceText: string) {
	const result = new Map<string, { eager: boolean; names: Set<string> }>();
	function add(name: string, eager: boolean, binding?: string | null) {
		const entry = result.get(name) ?? { eager: false, names: new Set<string>() };
		entry.eager ||= eager;
		// A named import cannot narrow a second import of the whole module.
		entry.names.add(binding ?? "*");
		result.set(name, entry);
	}
	for (const { moduleRequest, entries } of parsed.module.staticImports) {
		if (entries.length === 0) {
			add(moduleRequest.value, true);
		}
		for (const { importName, isType } of entries) {
			add(
				moduleRequest.value,
				!isType,
				importName.kind === "Default" ? "default" : importName.name,
			);
		}
	}
	for (const statement of parsed.module.staticExports) {
		for (const entry of statement.entries) {
			if (entry.moduleRequest) {
				add(entry.moduleRequest.value, !entry.isType, entry.importName.name);
			}
		}
	}
	let computed = false;
	function lazy({ source }: ESTree.ImportExpression | ESTree.TSImportType) {
		if (source.type === "Literal" && typeof source.value === "string") {
			add(source.value, false);
		} else if (
			source.type === "TemplateLiteral" &&
			source.expressions.length === 0 &&
			source.quasis[0]?.value.cooked != null
		) {
			add(source.quasis[0].value.cooked, false);
		} else {
			computed = true;
		}
	}
	if (/\bimport\s*[(/]/u.test(sourceText)) {
		new Visitor({ ImportExpression: lazy, TSImportType: lazy }).visit(parsed.program);
	}
	return { result, computed };
}

// Spring uses the mapped method name when @Operation supplies no operationId.
function* controllerOperations(source: string) {
	const declarations =
		/@(?:Get|Put|Post|Delete|Patch|Request)Mapping\b|\boperationId\s*=\s*"(?<id>\w+)"|\b(?:class|interface)\s+\w+|\bpublic\s+[\w.<>[\]?, ]+\s+(?<method>[a-z]\w*)\s*\(/gu;
	let mapped = false;
	let explicit = false;
	for (const token of source.matchAll(declarations)) {
		const { id, method } = token.groups ?? {};
		if (id !== undefined) {
			yield id;
			explicit = true;
		} else if (token[0].startsWith("@")) {
			mapped = true;
		} else {
			if (method !== undefined && mapped && !explicit) {
				yield method;
			}
			mapped = false;
			explicit = false;
		}
	}
}

export function operationOwners(root: string) {
	const dir = path.join(root, "server/application/src/main/java/de/tum/cit/aet/hephaestus");
	const owners = new Map<string, string>();
	if (!existsSync(dir)) {
		return owners;
	}
	for (const file of readdirSync(dir, { recursive: true, withFileTypes: true })) {
		if (!file.name.endsWith("Controller.java")) {
			continue;
		}
		const owner = path.relative(dir, file.parentPath).split(path.sep).slice(0, 2).join("/");
		const source = readFileSync(path.join(file.parentPath, file.name), "utf8");
		for (const id of controllerOperations(source)) {
			const previous = owners.get(id);
			if (previous !== undefined && previous !== owner) {
				throw new Error(
					`Give ${id} an explicit operationId. Both ${owner} and ${previous} declare it.`,
				);
			}
			owners.set(id, owner);
		}
	}
	return owners;
}

export function operationIds(to: string, names: ReadonlySet<string>) {
	const match = /^api\/(?:sdk|@tanstack\/react-query)(?:\/(?<id>\w+))?\.gen\.ts$/u.exec(to);
	if (!match) {
		return;
	}
	if (match.groups?.id !== undefined) {
		return [match.groups.id];
	}
	if (to === "api/sdk.gen.ts") {
		return [...names];
	}
	// The query generator exports a parameter merger alongside the operation wrappers.
	const wrappers = [...names].filter((name) => name !== "createInfiniteParams");
	if (names.size > 0 && wrappers.length === 0) {
		return;
	}
	return wrappers.map((name) =>
		name.replace(/(?:InfiniteQueryKey|InfiniteOptions|Options|Mutation|QueryKey)$/u, ""),
	);
}
