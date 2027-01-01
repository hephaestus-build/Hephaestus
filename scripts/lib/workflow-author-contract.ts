import path from "node:path";

import { createVirtualFileSystem } from "typescript/unstable/fs";
import { API, SignatureKind, SymbolFlags, type Type } from "typescript/unstable/sync";

const TOOLKIT = "runtime/src/reviews/workflows/contract/";
export const WORKFLOW_ENTRY = `${TOOLKIT}kit.ts`;
const ROOT = path.resolve(import.meta.dirname, "../..");

/** The entry and its relative imports from this revision. Reading them does not make their exports public. */
export async function workflowSources(read: (file: string) => Promise<string>) {
	const files = new Map<string, string>();
	async function visit(file: string) {
		if (files.has(file)) {
			return;
		}
		const text = await read(file);
		files.set(file, text);
		for (const { groups } of text.matchAll(
			/^\s*(?:import|export)\s+(?:(?:type\s+)?(?:\{[^}]*\}|[^\n;"']+)\s+from\s+)?["'](?<relative>\.[^"'\n]+)["']/gmu,
		)) {
			const relative = groups?.relative;
			if (relative === undefined) {
				continue;
			}
			const imported = path.posix.normalize(path.posix.join(path.posix.dirname(file), relative));
			if (!imported.startsWith(TOOLKIT)) {
				throw new Error(`The workflow author API reads outside its toolkit: ${imported}`);
			}
			await visit(imported);
		}
	}
	await visit(WORKFLOW_ENTRY);
	return files;
}

const cache = new Map<
	string,
	{
		members: ReadonlySet<string>;
		outcomes: readonly string[];
		severities: readonly string[];
	}
>();

function hasFlag(bits: SymbolFlags, flag: SymbolFlags) {
	// oxlint-disable-next-line eslint/no-bitwise -- TypeScript represents symbol flags as a bit mask.
	return (bits & flag) !== 0;
}

/** Public names and fields as TypeScript sees them, including type re-exports and inferred work views. */
export function workflowAuthorContract(files: ReadonlyMap<string, string>) {
	const sources = [...files].filter(([file]) => file.startsWith(TOOLKIT));
	const key = JSON.stringify(sources.toSorted(([a], [b]) => a.localeCompare(b)));
	const cached = cache.get(key);
	if (cached !== undefined) {
		return cached;
	}
	const root = path.join(ROOT, "runtime", ".workflow-author-contract");
	const config = path.join(root, "tsconfig.json");
	const packageRoot = path.join(root, TOOLKIT).toLowerCase();
	const entry = path.join(root, WORKFLOW_ENTRY);
	const virtual = createVirtualFileSystem(
		Object.fromEntries<string>([
			...sources.map(([file, text]) => [path.join(root, file), text] as const),
			[
				config,
				JSON.stringify({
					compilerOptions: {
						target: "ES2024",
						module: "NodeNext",
						strict: true,
						noEmit: true,
						skipLibCheck: true,
						types: [],
					},
					files: [WORKFLOW_ENTRY],
				}),
			],
		]),
	);
	// The sources of each revision are isolated. TypeScript can resolve installed dependencies from the checkout.
	const mount = root.toLowerCase();
	const mounted = (file: string) => {
		const normalized = file.toLowerCase();
		return normalized === mount || normalized.startsWith(`${mount}${path.sep}`);
	};
	const api = new API({
		cwd: ROOT,
		fs: {
			readFile: (file) => (mounted(file) ? (virtual.readFile?.(file) ?? null) : undefined),
			fileExists: (file) => (mounted(file) ? virtual.fileExists?.(file) : undefined),
			directoryExists: (dir) => (mounted(dir) ? virtual.directoryExists?.(dir) : undefined),
			getAccessibleEntries: (dir) =>
				mounted(dir) ? virtual.getAccessibleEntries?.(dir) : undefined,
			realpath: (file) => (mounted(file) ? file : undefined),
		},
	});
	try {
		const project = api.updateSnapshot({ openProjects: [config] }).getProject(config);
		const source = project?.program.getSourceFile(entry);
		if (project === undefined || source === undefined) {
			throw new Error(`Cannot read the workflow author entry ${WORKFLOW_ENTRY}.`);
		}
		const { checker } = project;
		const module = checker.getSymbolAtLocation(source);
		if (module === undefined) {
			throw new Error(`No workflow author exports in ${WORKFLOW_ENTRY}.`);
		}
		const members = new Set<string>();
		const outcomes: string[] = [];
		let severities: string[] = [];
		const fields = (type: Type | undefined, name: string, parents: ReadonlySet<number>): void => {
			if (type === undefined || parents.has(type.id)) {
				return;
			}
			const next = new Set([...parents, type.id]);
			if (type.isUnionType()) {
				for (const variant of type.getTypes()) {
					const outcome = checker.getPropertyOfType(variant, "outcome");
					const literal = outcome === undefined ? undefined : checker.getTypeOfSymbol(outcome);
					if (name === "Judgment" && literal?.isStringLiteralType() === true) {
						outcomes.push(literal.value);
						fields(variant, `Judgment[${literal.value}]`, next);
					} else {
						fields(variant, name, next);
					}
				}
				return;
			}
			if (!type.isObjectType() && !type.isIntersectionType()) {
				return;
			}
			for (const property of checker.getPropertiesOfType(type)) {
				if (
					!((name === "Kit" || name === "Reads") && property.declarations.length === 0) &&
					!property.declarations.some(({ path: file }) =>
						file.toLowerCase().startsWith(packageRoot),
					)
				) {
					continue;
				}
				const field = `${name}.${property.name}`;
				members.add(field);
				fields(checker.getTypeOfSymbol(property), field, next);
			}
			for (const signature of checker.getSignaturesOfType(type, SignatureKind.Call)) {
				const call = `${name}()`;
				members.add(call);
				fields(checker.getReturnTypeOfSignature(signature), call, next);
			}
			if (type.isTypeReference()) {
				for (const argument of checker.getTypeArguments(type)) {
					fields(argument, `${name}[]`, next);
				}
			}
		};

		for (const exported of checker.getExportsOfModule(module)) {
			members.add(exported.name);
			const symbol = hasFlag(exported.flags, SymbolFlags.Alias)
				? checker.getAliasedSymbol(exported)
				: exported;
			if (
				symbol.declarations.some(({ path: file }) => file.toLowerCase().startsWith(packageRoot))
			) {
				const type = hasFlag(symbol.flags, SymbolFlags.Type)
					? checker.getDeclaredTypeOfSymbol(symbol)
					: checker.getTypeOfSymbol(symbol);
				fields(type, exported.name, new Set());
				if (exported.name === "Severity" && type !== undefined) {
					severities = (type.isUnionType() ? type.getTypes() : [type]).flatMap((literal) =>
						literal.isStringLiteralType() ? [literal.value] : [],
					);
				}
			}
		}
		if (
			(members.has("Judgment") && outcomes.length === 0) ||
			(members.has("Severity") && severities.length === 0)
		) {
			throw new Error("Cannot resolve the workflow author result types.");
		}
		const contract = { members, outcomes: outcomes.toSorted(), severities: severities.toSorted() };
		cache.set(key, contract);
		return contract;
	} finally {
		api.close();
	}
}
