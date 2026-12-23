import nodePath from "node:path";
import { frozenRoot, main, packageName, root, type Sources, testRoot, typeName } from "./paths.ts";
import { externalNames } from "./references.ts";
import { isStore, projectStores } from "./store.ts";

import homes from "./homes.json" with { type: "json" };
import mapping from "./mapping.json" with { type: "json" };

export { application, main, packageName, root, type Sources, testRoot, typeName } from "./paths.ts";
const owners = new Set(Object.values(mapping.targets).map((target) => target.package));
const rules = mapping.rules
	.map(({ path, to }) => {
		const space = path.slice(0, path.indexOf(":"));
		const pattern = path.slice(space.length + 1);
		const glob = pattern.includes("*");
		const length = glob ? pattern.indexOf("*") : pattern.length;
		const match = glob
			? new RegExp(`^${pattern.replaceAll(".", String.raw`\.`).replaceAll("*", "[^/]*")}$`, "u")
			: undefined;
		return { space, pattern, to, match, rank: 2 * length + Number(!glob) };
	})
	.toSorted((a, b) => b.rank - a.rank);

function matches(rule: (typeof rules)[number], path: string) {
	return rule.match
		? rule.match.test(path)
		: rule.pattern === "" || path === rule.pattern || path.startsWith(`${rule.pattern}/`);
}

function mappedOwner(space: string, path: string) {
	const first = path.split("/")[0] ?? "";
	// Practices and mentor already exist and still have exceptions under their roots.
	if (
		(space === "java" || space === "test") &&
		owners.has(first) &&
		first !== "practices" &&
		first !== "mentor"
	) {
		return `owner:${first}`;
	}
	for (const scope of space === "test" ? ["test", "java"] : [space]) {
		let winner;
		for (const rule of rules) {
			if (winner && rule.rank < winner.rank) {
				break;
			}
			if (rule.space !== scope) {
				continue;
			}
			if (matches(rule, path)) {
				if (winner) {
					throw new Error(`ambiguous mapping: ${path}`);
				}
				winner = rule;
			}
		}
		if (winner) {
			return winner.to;
		}
	}
	return null;
}

function destination(owner: string, path: string) {
	const prefix = path.split("/")[0];
	if (prefix === owner) {
		return path;
	}
	// Keep the relative hierarchy, except for roots that change name.
	if (
		(owner === "accounts" && prefix === "account") ||
		(owner === "workspaces" && prefix === "workspace") ||
		(owner === "agentruns" && prefix === "agent")
	) {
		return `${owner}${path.slice(prefix.length)}`;
	}
	return `${owner}/${path}`;
}

const moved = {
	packages: new Map(Object.entries(homes.packages)),
	types: new Map(Object.entries(homes.types)),
	testPackages: new Map(Object.entries(homes.testPackages)),
	tests: new Map(Object.entries(homes.tests)),
};

// One step from a former name to the place that homes.json gives. A class without a home has no step.
function step(space: "java" | "test", path: string) {
	const name = path.replace(/\.java$/u, "").replaceAll("/", ".");
	const simple = name.slice(name.lastIndexOf(".") + 1);
	const test = space === "test";
	const exact = (test ? moved.tests.get(name) : undefined) ?? moved.types.get(name);
	let pkg = name.slice(0, Math.max(name.lastIndexOf("."), 0));
	let tail = "";
	let home = exact;
	while (home === undefined && pkg !== "") {
		home = (test ? moved.testPackages.get(pkg) : undefined) ?? moved.packages.get(pkg);
		if (home === undefined) {
			tail = `.${pkg.slice(pkg.lastIndexOf(".") + 1)}${tail}`;
			pkg = pkg.slice(0, Math.max(pkg.lastIndexOf("."), 0));
		}
	}
	if (home === undefined) {
		return;
	}
	const target = exact === undefined ? home + tail : home;
	return `${(target === "" ? simple : `${target}.${simple}`).replaceAll(".", "/")}.java`;
}

// The place of a source below the application package once only the owners and the platform remain at its top.
// A later move can move a class again, so an earlier name follows each step to the last place.
function settled(space: "java" | "test", path: string) {
	const seen = new Set<string>();
	let home = step(space, path);
	while (home !== undefined) {
		const next = step(space, home);
		if (next === undefined || next === home) {
			return home;
		}
		if (seen.has(next)) {
			throw new Error(`circular home: ${path}`);
		}
		seen.add(next);
		home = next;
	}
	return home;
}

function place(space: "java" | "test", path: string) {
	const owner = mappedOwner(space, path);
	const first =
		owner !== null && owner.startsWith("owner:")
			? destination(owner.slice("owner:".length), path)
			: path;
	return { first, home: settled(space, first) };
}

/** Homes of types that match no file. Their files can have moved already, or exist only on another branch. */
export function unmatchedHomes(files: Iterable<string>) {
	const open = new Set([
		...[...moved.types.keys()].map((name) => `java:${name}`),
		...[...moved.tests.keys()].map((name) => `test:${name}`),
	]);
	for (const file of files) {
		for (const [space, dir] of [
			["java", main],
			["test", testRoot],
		] as const) {
			if (file.startsWith(dir)) {
				const { first } = place(space, file.slice(dir.length));
				open.delete(`${space}:${first.replace(/\.java$/u, "").replaceAll("/", ".")}`);
			}
		}
	}
	return [...open].map((name) => `unmatched home ${name}`).toSorted();
}

/** The place of a source after both moves, from any name that it had before one of them. */
export function placed(space: "java" | "test", path: string) {
	const { first, home } = place(space, path);
	return home ?? first;
}

const newNames: ReadonlyMap<string, string> = new Map(Object.entries<string>(homes.names));

/** The path of a production source that arrived at its place, with the new name that homes.json gives the class there. */
export function renamed(path: string, given: ReadonlyMap<string, string> = newNames) {
	const name = given.get(path.replace(/\.java$/u, "").replaceAll("/", "."));
	return name === undefined ? path : `${nodePath.posix.dirname(path)}/${name}.java`;
}

/** The present text of a production source, by its path below the source root. */
type ReadSource = (file: string) => string | undefined;

/** Whether a nested type is a class of its own now: the class is there, and its old class no longer declares the type. */
function leftItsClass(outer: string, nested: string, target: string, read: ReadSource) {
	const source = (type: string) => read(`${type.replaceAll(".", "/")}.java`);
	const declaration = new RegExp(
		String.raw`\b(?:class|enum|interface|record)\s+${RegExp.escape(nested)}\b`,
		"u",
	);
	return source(target) !== undefined && !declaration.test(source(outer) ?? "");
}

/**
 * A debt list with the new names of nested types. A nested type has no file, so its class gives its place. A name with
 * a package is the full new address of a nested type that became a class of its own.
 */
export function withNestedNames(
	list: string,
	read: ReadSource,
	given: ReadonlyMap<string, string> = newNames,
) {
	let result = list;
	for (const [type, name] of given) {
		const [outer = "", nested] = type.split("$");
		if (nested === undefined) {
			continue;
		}
		const ownClass = name.includes(".");
		if (ownClass && !leftItsClass(outer, nested, name, read)) {
			continue;
		}
		result = result.replaceAll(
			new RegExp(String.raw`\b${RegExp.escape(`${root}.${type}`)}\b`, "gu"),
			() => `${root}.${ownClass ? name : `${outer}$${name}`}`,
		);
	}
	return result;
}

// Each class needs an owner, the platform, the application root or a home of its own in homes.json.
function destinationOf(file: string) {
	const dir = file.startsWith(main) ? main : testRoot;
	const path = file.slice(dir.length);
	const { first, home } = place(dir === main ? "java" : "test", path);
	const [top = "", ...rest] = first.split("/");
	const owned = rest.length === 0 || top === "platform" || owners.has(top);
	if (home === undefined && !owned && !file.endsWith("/package-info.java")) {
		throw new Error(`unmapped path: ${file}`);
	}
	return dir + (home ?? first);
}

function selection(files: Sources) {
	const groups = new Map<string, string[]>();
	const paths = new Map<string, string>();
	for (const file of [...files.keys()].toSorted()) {
		if (!file.endsWith(".java") || file.startsWith(frozenRoot)) {
			continue;
		}
		if (!file.startsWith(main) && !file.startsWith(testRoot)) {
			throw new Error(`unmapped Java path: ${file}`);
		}
		const pkg = packageName(file);
		groups.set(pkg, [...(groups.get(pkg) ?? []), file]);
		const target = destinationOf(file);
		if (target !== file) {
			paths.set(file, target);
		}
	}
	// The description of a split package stays with the sources that keep their place.
	for (const group of groups.values()) {
		const info = group.find((file) => file.endsWith("/package-info.java"));
		if (info !== undefined && group.some((file) => file !== info && !paths.has(file))) {
			paths.delete(info);
		}
	}
	return paths;
}

// Two packages can become one. Their descriptions meet, and the one with the most to say stays: the description that
// keeps its place, then a module, then a named interface.
function mergedDescriptions(files: Sources, paths: Map<string, string>) {
	const meeting = new Map<string, string[]>();
	for (const file of files.keys()) {
		if (file.startsWith(main) && file.endsWith("/package-info.java")) {
			const target = paths.get(file) ?? file;
			meeting.set(target, [...(meeting.get(target) ?? []), file]);
		}
	}
	const dropped = new Map<string, string>();
	for (const [target, sources] of meeting) {
		const weight = (file: string) =>
			4 * Number(file === target) +
			2 * Number(files.get(file)?.includes("ApplicationModule(")) +
			Number(files.get(file)?.includes("NamedInterface("));
		const [, ...rest] = sources.toSorted((a, b) => weight(b) - weight(a) || a.localeCompare(b));
		for (const file of rest) {
			dropped.set(file, target);
			paths.delete(file);
		}
	}
	return dropped;
}

export function plan(files: Sources) {
	const paths = selection(files);
	const dropped = mergedDescriptions(files, paths);
	const types = new Map<string, string>();
	const create = new Map<string, string>();
	const targets = new Set<string>();
	for (const target of paths.values()) {
		if (files.has(target) || targets.has(target)) {
			throw new Error(`destination collision: ${target}`);
		}
		targets.add(target);
	}
	for (const [file, target] of paths) {
		if (file.endsWith("/package-info.java")) {
			continue;
		}
		types.set(typeName(file), typeName(target));
		if (!file.startsWith(main)) {
			continue;
		}
		const info = `${nodePath.posix.dirname(target)}/package-info.java`;
		if (!files.has(info) && !targets.has(info)) {
			create.set(info, `@org.jspecify.annotations.NullMarked\npackage ${packageName(target)};\n`);
		}
	}

	const modules = moduleNames(files, paths);
	const unchanged = new Set(
		[...files.keys()].filter((file) => file.endsWith(".java") && !paths.has(file)).map(typeName),
	);
	const names = externalNames(new Map([...files].filter(([file]) => !isStore(file))), {
		root,
		paths,
		types,
		modules,
		unchanged,
		create,
	});
	for (const [file, projected] of projectStores(files, paths)) {
		names.edits.set(file, new Map([[files.get(file) ?? "", projected]]));
		names.entries.push(`architecture store ${file}`);
	}
	const external = [...names.edits.keys()].filter((file) => !file.endsWith(".java"));
	return { paths, dropped, types, modules, create, names, external };
}
export type Move = ReturnType<typeof plan>;

const relative = (name: string) => name.slice(root.length + 1);

// Only the owners and the platform are modules after the move, so the first package names the module.
function moduleOf(file: string) {
	return relative(packageName(file)).split(".")[0] ?? "";
}

function moduleNames(files: Sources, paths: Sources) {
	const modules = new Map<string, string>();
	const declarations = [...files.keys()]
		.filter(
			(file) =>
				file.startsWith(main) &&
				file.endsWith("/package-info.java") &&
				/@(?:org\.springframework\.modulith\.)?ApplicationModule\b/u.test(files.get(file) ?? ""),
		)
		.toSorted((a, b) => b.length - a.length || a.localeCompare(b));
	const roots = declarations.map(packageName);
	for (const file of declarations) {
		const target = paths.get(file);
		if (target !== undefined) {
			modules.set(relative(packageName(file)), moduleOf(target));
		}
	}
	// Named interfaces can be declared on individual types. Never retarget a
	// shared name when the original module still supplies part of the interface.
	const aliases = new Map<string, Set<string>>();
	for (const file of [...files.keys()].toSorted()) {
		if (!file.startsWith(main)) {
			continue;
		}
		const source = files.get(file) ?? "";
		if (!source.includes("NamedInterface")) {
			continue;
		}
		const pkg = packageName(file);
		const parent = roots.find((p) => pkg === p || pkg.startsWith(`${p}.`));
		if (parent === undefined) {
			continue;
		}
		const module = relative(parent);
		for (const match of source.matchAll(
			/@(?:org\.springframework\.modulith\.)?NamedInterface\(\s*(?:(?:name|value)\s*=\s*)?"(?<name>[\w-]+)"\s*\)/gu,
		)) {
			const name = match.groups?.name ?? "";
			const key = `${module}::${name}`;
			const values = aliases.get(key) ?? new Set<string>();
			values.add(`${moduleOf(paths.get(file) ?? file)}::${name}`);
			aliases.set(key, values);
		}
	}
	for (const [key, values] of aliases) {
		const [value] = values;
		if (values.size > 1) {
			modules.set(key, "?");
		} else if (value !== undefined && key !== value) {
			modules.set(key, value);
		}
	}
	return modules;
}
