import nodePath from "node:path";
import { stringify } from "yaml";
import { nestedGrant } from "./nested.ts";
import { application, main, packageName, root, type Sources, testRoot, typeName } from "./paths.ts";
import { externalNames } from "./references.ts";
import { isStore, projectStores, tableOwners } from "./store.ts";

import homes from "./homes.json" with { type: "json" };
import mapping from "./mapping.json" with { type: "json" };

export { application, main, packageName, root, type Sources, testRoot, typeName } from "./paths.ts";
export const owners = Object.values(mapping.targets).map((target) => target.package);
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

// Each scope that a rule can match, as in mappedOwner.
const spaces = [
	["java", main],
	["java", testRoot],
	["test", testRoot],
	["res", `${application}src/main/resources/`],
	["testres", `${application}src/test/resources/`],
	["file", application],
] as const;

/** Rules that match no file. Their files can have moved already, or exist only on another branch. */
export function unmatchedRules(files: Iterable<string>) {
	const open = new Set(rules.filter((rule) => rule.pattern !== ""));
	for (const file of files) {
		for (const [space, dir] of spaces) {
			const path = file.startsWith(dir) ? file.slice(dir.length) : undefined;
			for (const rule of path === undefined ? [] : open) {
				if (rule.space === space && matches(rule, path ?? "")) {
					open.delete(rule);
				}
			}
		}
	}
	return [...open]
		.map((rule) => `unmatched mapping rule ${rule.space}:${rule.pattern} -> ${rule.to}`)
		.toSorted();
}

function matches(rule: (typeof rules)[number], path: string) {
	return rule.match
		? rule.match.test(path)
		: rule.pattern === "" || path === rule.pattern || path.startsWith(`${rule.pattern}/`);
}

export function mappedOwner(space: string, path: string) {
	const first = path.split("/")[0] ?? "";
	// Practices and mentor already exist and still have exceptions under their roots.
	if (
		(space === "java" || space === "test") &&
		owners.includes(first) &&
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

export function classify(space: string, path: string) {
	const owner = mappedOwner(space, path);
	if (owner === null) {
		throw new Error(`unmapped: ${space}:${path}`);
	}
	return owner;
}

export function assignment(file: string) {
	for (const [dir, space] of [
		[main, "java"],
		[testRoot, "test"],
		[`${application}src/main/resources/`, "res"],
		[`${application}src/test/resources/`, "testres"],
		[application, "file"],
	] as const) {
		if (file.startsWith(dir)) {
			return classify(space, file.slice(dir.length));
		}
	}
	throw new Error(`unmapped path: ${file}`);
}

export function destination(owner: string, path: string) {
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

/** The place of a source below the application package once only the owners and the platform remain at its top. */
export function settled(space: "java" | "test", path: string) {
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
		return path;
	}
	const target = exact === undefined ? home + tail : home;
	return `${(target === "" ? simple : `${target}.${simple}`).replaceAll(".", "/")}.java`;
}

/** The place of a source after both moves, from any name that it had before one of them. */
export function placed(space: "java" | "test", path: string) {
	const owner = mappedOwner(space, path);
	const first = owner?.startsWith("owner:")
		? destination(owner.slice("owner:".length), path)
		: path;
	return settled(space, first);
}

function selection(scope: string, files: Sources) {
	const selections = new Map([
		["all", owners],
		["pilot", ["accounts", "operations"]],
	]);
	const selected = selections.get(scope) ?? [scope];
	if (!selected.every((name) => owners.includes(name))) {
		throw new Error(`Unknown owner. Choose pilot, all, or ${owners.join(", ")}`);
	}
	const groups = new Map<string, string[]>();
	const paths = new Map<string, string>();

	for (const file of [...files.keys()].toSorted()) {
		if (!file.endsWith(".java")) {
			continue;
		}
		const dir = file.startsWith(main) ? main : testRoot;
		if (!file.startsWith(dir)) {
			throw new Error(`unmapped Java path: ${file}`);
		}
		const path = file.slice(dir.length);
		const pkg = packageName(file);
		const group = groups.get(pkg) ?? [];
		groups.set(pkg, group);
		group.push(file);
		const assigned = assignment(file);
		const owner = assigned.slice("owner:".length);
		const owned = assigned.startsWith("owner:");
		if (scope !== "all" && (!owned || !selected.includes(owner))) {
			continue;
		}
		const target = `${dir}${scope === "all" ? placed(dir === main ? "java" : "test", path) : destination(owner, path)}`;
		if (target === file) {
			continue;
		}
		paths.set(file, target);
	}

	return { paths, groups };
}
function packageMoves(groups: Map<string, string[]>, paths: Map<string, string>) {
	const packages = new Map<string, string>();
	const split = new Map<string, string>();
	for (const [pkg, group] of groups) {
		const anchor =
			group.find((file) => !paths.has(file)) ??
			group.find((file) => file.endsWith("/package-info.java")) ??
			group[0];
		if (anchor === undefined) {
			continue;
		}
		const primary = packageName(paths.get(anchor) ?? anchor);
		// Move outliers first. ChangePackage then takes the remaining declarations
		// (including package-info) together, even in a multi-owner run.
		if (primary !== pkg) {
			packages.set(pkg, primary);
		}
		for (const file of group) {
			const target = paths.get(file);
			if (target === undefined || packageName(target) === primary) {
				continue;
			}
			if (file.endsWith("/package-info.java")) {
				paths.delete(file);
			} else {
				split.set(typeName(file), typeName(target));
			}
		}
	}
	return { packages, split };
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
	const dropped = new Set<string>();
	for (const [target, sources] of meeting) {
		const weight = (file: string) =>
			4 * Number(file === target) +
			2 * Number(files.get(file)?.includes("ApplicationModule(")) +
			Number(files.get(file)?.includes("NamedInterface("));
		const [, ...rest] = sources.toSorted((a, b) => weight(b) - weight(a) || a.localeCompare(b));
		for (const file of rest) {
			dropped.add(file);
			paths.delete(file);
		}
	}
	return dropped;
}

// A type moved out of a package can still use a sibling that remains there.
// ChangePackage does not add that import to a file that has already left.
// A final ChangeType for the sibling asks OpenRewrite to bind its references,
// including when its old and new names are identical.
function importBindings(
	files: Sources,
	groups: Map<string, string[]>,
	split: Sources,
	types: Sources,
) {
	const bindings = new Map<string, string>();
	for (const group of groups.values()) {
		const used = new Set<string>();
		for (const file of group) {
			if (split.has(typeName(file))) {
				for (const token of files.get(file)?.match(/\b[A-Z]\w*\b/gu) ?? []) {
					used.add(token);
				}
			}
		}
		for (const file of group) {
			const name = typeName(file);
			if (!split.has(name) && used.has(nodePath.posix.basename(file, ".java"))) {
				bindings.set(name, types.get(name) ?? name);
			}
		}
	}
	return bindings;
}

export function plan(owner: string, files: Sources) {
	const { paths, groups } = selection(owner, files);
	const { packages, split } = packageMoves(groups, paths);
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

	const bindings = importBindings(files, groups, split, types);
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
	return {
		owner,
		paths,
		dropped,
		packages,
		types,
		split,
		bindings,
		modules,
		create,
		names,
		external,
	};
}
const relative = (name: string) => name.slice(root.length + 1);

function containingModule(file: string, parent: string) {
	const pkg = relative(packageName(file));
	return pkg === parent || pkg.startsWith(`${parent}.`) ? parent : (pkg.split(".")[0] ?? parent);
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
			const key = relative(packageName(file));
			modules.set(key, nestedGrant(key, paths) ?? relative(packageName(target)));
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
			const target = containingModule(paths.get(file) ?? file, modules.get(module) ?? module);
			const values = aliases.get(key) ?? new Set<string>();
			values.add(nestedGrant(key, paths) ?? `${target}::${name}`);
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
export function projectPath(file: string) {
	// The Maven scanner skips dot directories and unrecognized file types.
	// Keep external inputs under the same plain-text mask as the stores.
	if (!file.endsWith(".java") && !isStore(file)) {
		return `src/main/resources/tracked/${file.replaceAll("%", "%25").replaceAll(".", "%2E")}.txt`;
	}
	return file.startsWith(application) ? file.slice(application.length) : file;
}
export type Move = ReturnType<typeof plan>;

export function recipe(move: Move) {
	const recipeList: Record<string, object>[] = [];
	for (const [oldFullyQualifiedTypeName, newFullyQualifiedTypeName] of [
		...move.split,
		...move.bindings,
	]) {
		recipeList.push({
			"org.openrewrite.java.ChangeType": {
				oldFullyQualifiedTypeName,
				newFullyQualifiedTypeName,
				ignoreDefinition: false,
			},
		});
	}
	for (const [oldPackageName, newPackageName] of move.packages) {
		recipeList.push({
			"org.openrewrite.java.ChangePackage": { oldPackageName, newPackageName, recursive: false },
		});
	}
	for (const [file, fileContents] of move.create) {
		recipeList.push({
			"org.openrewrite.text.CreateTextFile": {
				fileContents,
				relativeFileName: file.slice(application.length),
				overwriteExisting: false,
			},
		});
	}
	function replace(filePattern: string, find: string, replacement: string) {
		recipeList.push({
			"org.openrewrite.text.FindAndReplace": {
				filePattern,
				find,
				replace: replacement,
				caseSensitive: true,
				regex: true,
			},
		});
	}
	// Text recipes run last because OpenRewrite converts their targets to plain text.
	for (const [file, changes] of move.names.edits) {
		const target = move.paths.get(file) ?? file;
		for (const [from, to] of changes) {
			if (isStore(file) || file === tableOwners) {
				// Replace only the exact old blob. A type can recur in a reason or comment.
				const literal = from.replaceAll(String.raw`\E`, String.raw`\E\\E\Q`);
				replace(
					projectPath(file),
					String.raw`\A\Q${literal}\E\z`,
					to.replaceAll(/[\\$]/gu, (char) => `\\${char}`),
				);
				continue;
			}
			const token = String.raw`\Q${from}\E(?![\w$])`;
			const find =
				to === "" && file.endsWith("/package-info.java")
					? String.raw`(?m)^[ \t]*${token}[ \t]*\r?\n|${token}`
					: token;
			replace(
				projectPath(target),
				find,
				to.replaceAll(/[\\$]/gu, (char) => `\\${char}`),
			);
		}
	}
	return stringify(
		{
			type: "specs.openrewrite.org/v1beta/recipe",
			name: `build.hephaestus.Move.${move.owner}`,
			displayName: `Move ${move.owner}`,
			description: `Move the Java sources owned by ${move.owner}.`,
			recipeList,
		},
		{ lineWidth: 0 },
	);
}
