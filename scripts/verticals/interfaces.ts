import { nestedGrant } from "./nested.ts";
import { main, packageName, root, type Sources, typeName } from "./paths.ts";
import type { Names } from "./references.ts";

import mapping from "./mapping.json" with { type: "json" };

const info = "/package-info.java";
const named =
	/@(?:org\.springframework\.modulith\.)?NamedInterface\(\s*(?:(?:name|value)\s*=\s*)?"(?<name>[\w-]+)"\s*\)/u;
const declaration = /@(?:org\.springframework\.modulith\.)?ApplicationModule\b/u;

interface Member {
	file: string;
	key: string;
	destination: string;
	annotation: string;
}

function grants(source: string, token: string, values: string[]) {
	// Leave each grant on its own line so the next move can remove it independently.
	const indent = /\r?\n[\t ]*$/u.exec(source.slice(0, source.indexOf(token)))?.[0];
	return values.map((value) => `"${value}"`).join(`,${indent ?? " "}`);
}

function code(source: string) {
	return source.replaceAll(/"""[\s\S]*?"""|"(?:[^"\\\n]|\\.)*"|\/\*[\s\S]*?\*\/|\/\/[^\n]*/gu, " ");
}

// Imports alone do not prove a use. A static import can refer to an enum
// member, and a type can be used without an import in its original package.
function uses<T>(file: string, source: string, contracts: ReadonlyMap<string, T>) {
	const imports = new Map<string, string>();
	const pkg = packageName(file);
	const body = code(source).replaceAll(
		/\bimport\s+(?:static\s+)?(?<name>[\w.]+);/gu,
		(_, name: string) => {
			imports.set(name.slice(name.lastIndexOf(".") + 1), name);
			return "";
		},
	);
	const found = new Set<T>();
	for (const match of body.matchAll(/\b(?:[a-z]\w*\.)*[A-Z]\w*|\b[a-z]\w*/gu)) {
		const token = match[0];
		if (!imports.has(token) && !token.includes(".") && /^[a-z]/u.test(token)) {
			continue;
		}
		const name = token.includes(".") ? token : (imports.get(token) ?? `${pkg}.${token}`);
		const type = /^(?:[a-z]\w*\.)+[A-Z]\w*/u.exec(name)?.[0];
		const member = contracts.get(type ?? "");
		if (member !== undefined && type !== typeName(file)) {
			found.add(member);
		}
	}
	return found;
}

export const mentor = `${main}mentor/package-info.java`;

const dependenciesList = /\b(?<anchor>allowedDependencies\s*=\s*\{)(?<dependencies>[^}]*)\}/u;

function allowedKeys(allowed: string) {
	return [
		...allowed
			.replaceAll(/\/\*[\s\S]*?\*\/|\/\/[^\n]*/gu, "")
			.matchAll(/"(?<name>[\w.-]+(?:::[\w-]+)?)"/gu),
	].map((match) => match[1] ?? "");
}

function originalDependencies(file: string, files: Sources) {
	let pkg = file.slice(0, file.lastIndexOf("/"));
	while (pkg.length > main.length && !declaration.test(files.get(pkg + info) ?? "")) {
		pkg = pkg.slice(0, pkg.lastIndexOf("/"));
	}
	return allowedKeys(dependenciesList.exec(files.get(pkg + info) ?? "")?.[2] ?? "");
}

// Only these two contracts follow a caller into Mentor. Check the original
// caller's grant and a real use, whether Work moves first or in the same step.
export function mentorEvidence(files: Sources, paths: Sources) {
	const [, anchor, allowed] = dependenciesList.exec(files.get(mentor) ?? "") ?? [];
	if (anchor === undefined || allowed === undefined) {
		return;
	}
	const callers = [...paths].filter(
		([file, target]) => target.startsWith(`${main}mentor/`) && !file.endsWith(info),
	);
	if (callers.length === 0) {
		return;
	}
	const evidence = new Map([
		[`${root}.evidence`, "evidence"],
		[`${root}.evidence.capture`, "evidence::capture"],
		[`${root}.work.evidence`, "work::evidence"],
		[`${root}.work.evidence.capture`, "work::evidence-capture"],
	]);
	const types = new Map<string, string>();
	for (const file of files.keys()) {
		if (file.startsWith(main) && !file.endsWith(info)) {
			const key = evidence.get(packageName(file));
			if (key !== undefined) {
				types.set(typeName(file), key);
			}
		}
	}
	const existing = new Set(allowedKeys(allowed).map((key) => nestedGrant(key, paths) ?? key));
	const missing = new Set<string>();
	for (const [file] of callers) {
		const used = uses(file, files.get(file) ?? "", types);
		if (used.size === 0) {
			continue;
		}
		const keys = originalDependencies(file, files);
		for (const key of used) {
			const grant = nestedGrant(key, paths) ?? key;
			if (keys.includes(key) && !existing.has(grant)) {
				missing.add(grant);
			}
		}
	}
	if (missing.size === 0) {
		return;
	}
	const indent = /^\s*\n[\t ]*/u.exec(allowed)?.[0] ?? " ";
	const additions = [...missing]
		.toSorted()
		.map((key) => `${indent}"${key}",`)
		.join("");
	return { anchor, replacement: anchor + additions };
}

export function splitInterfaces(
	files: Sources,
	move: Names,
	reference: (surface: string, file: string, name: string, from?: string, to?: string) => void,
) {
	const sources = [...files.keys()]
		.filter((file) => file.includes("/src/main/java/") && file.endsWith(".java"))
		.toSorted();
	const modules = sources.filter(
		(file) => file.endsWith(info) && declaration.test(files.get(file) ?? ""),
	);
	const target = (file: string) => move.paths.get(file) ?? file;
	const relative = (file: string) => packageName(file).slice(move.root.length + 1);
	const previous = modules.map(relative);
	const remaining = modules.filter((file) => nestedGrant(relative(file), move.paths) === undefined);
	const next = remaining.map((file) => relative(target(file)));
	function owner(file: string, projected: boolean) {
		const pkg = relative(file);
		let result = pkg.split(".")[0] ?? "";
		for (const candidate of projected ? next : previous) {
			if (
				(pkg === candidate || pkg.startsWith(`${candidate}.`)) &&
				candidate.length > result.length
			) {
				result = candidate;
			}
		}
		return result;
	}
	// A second package or type with the same name would silently join the grant.
	const nestedInterfaces = new Set(
		[...move.modules.keys()]
			.map((key) => nestedGrant(key, move.paths))
			.filter((grant) => grant !== undefined),
	);
	function checkNestedInterface(file: string) {
		const name = named.exec(files.get(file) ?? "")?.[1];
		if (name === undefined) {
			return;
		}
		if (nestedInterfaces.has(`${owner(target(file), true)}::${name}`)) {
			reference("Modulith interface collision", file, name);
		}
		// An unreviewed alias could join an existing interface of the new owner.
		const parent = owner(file, false);
		if (
			nestedGrant(parent, move.paths) !== undefined &&
			(nestedGrant(`${parent}::${name}`, move.paths) === undefined ||
				!file.endsWith(info) ||
				relative(file) !== `${parent}.${name}`)
		) {
			reference("Modulith unknown nested interface", file, name);
		}
	}
	function collectMembers() {
		const members = new Map<string, Member[]>();
		for (const file of sources) {
			if (nestedInterfaces.size > 0) {
				checkNestedInterface(file);
			}
			if (file.endsWith(info)) {
				continue;
			}
			const sibling = file.slice(0, file.lastIndexOf("/")) + info;
			const annotation = named.test(files.get(sibling) ?? "") ? sibling : file;
			const name = named.exec(files.get(annotation) ?? "")?.[1];
			if (name === undefined) {
				continue;
			}
			const key = `${owner(file, false)}::${name}`;
			const group = members.get(key) ?? [];
			group.push({
				file,
				key,
				annotation,
				destination: nestedGrant(key, move.paths) ?? `${owner(target(file), true)}::${name}`,
			});
			members.set(key, group);
		}
		return members;
	}
	const members = collectMembers();
	// Moving a module declaration can leave a named interface on the old
	// top-level module. Its grant is unchanged only if its membership is too.
	const retained = new Set<string>();
	for (const [key, group] of members) {
		const parent = key.split("::")[0] ?? "";
		if (!move.modules.has(parent) || move.modules.has(key) || parent.includes(".")) {
			continue;
		}
		const packages = new Set(
			group.filter((m) => m.annotation.endsWith(info)).map((m) => packageName(m.annotation)),
		);
		if (
			!sources.some((file) => target(file) !== file && packages.has(packageName(target(file)))) &&
			group.every(
				(m) =>
					m.destination === key &&
					target(m.file) === m.file &&
					target(m.annotation) === m.annotation,
			) &&
			![...members].some(
				([other, types]) => other !== key && types.some((m) => m.destination === key),
			)
		) {
			retained.add(key);
		}
	}
	// The pilot creates <owner>.<original>. Type annotations travel with
	// their declarations. A package annotation can leave the new half private.
	function earlierSplits() {
		const packages = Map.groupBy([...members.values()].flat(), (member) => relative(member.file));
		const split = new Set<string>();
		for (const file of sources) {
			if (!file.endsWith(info)) {
				continue;
			}
			const pkg = relative(file);
			const [prefix = "", ...rest] = pkg.split(".");
			if (!Object.hasOwn(mapping.targets, `owner:${prefix}`)) {
				continue;
			}
			for (const original of packages.get(rest.join(".")) ?? []) {
				if (original.annotation.endsWith(info)) {
					split.add(original.key);
				}
				const name = original.key.slice(original.key.indexOf("::"));
				const alias = original.key.replaceAll(/\.|::/gu, "-");
				for (const member of packages.get(pkg) ?? []) {
					if (member.key.endsWith(name) || member.key.endsWith(`::${alias}`)) {
						split.add(original.key);
						split.add(member.key);
					}
				}
			}
		}
		return split;
	}
	const earlier = earlierSplits();
	const contracts = new Map<string, Member>();
	const splits = new Set<string>();
	for (const [key, group] of members) {
		const split = new Set(group.map((m) => m.destination)).size > 1;
		if (split) {
			splits.add(key);
		} else if (!earlier.has(key)) {
			continue;
		}
		for (const member of group) {
			contracts.set(typeName(member.file), member);
			if (!split) {
				continue;
			}
			// A moved SPI must not join an unrelated interface of the same
			// name (for example, account goals and provider identities).
			const alias = member.destination;
			if (
				[...members].some(
					([other, types]) => other !== key && types.some((t) => t.destination === alias),
				)
			) {
				member.destination = `${alias.slice(0, alias.indexOf("::"))}::${key.replaceAll(/\.|::/gu, "-")}`;
			}
		}
	}

	const dependencies = new Map<string, Map<string, Set<string>>>();
	const previousUses = new Set<string>();
	const published = new Set<string>();
	function collectDependencies() {
		for (const file of sources) {
			if (file.endsWith(info)) {
				continue;
			}
			const source = files.get(file) ?? "";
			if (/^import (?:static )?de\.tum\.cit\.aet\.hephaestus\.[\w.]+\.\*;/mu.test(source)) {
				reference("Modulith wildcard import", file, "unknown consumer");
				continue;
			}
			const consumer = owner(target(file), true);
			for (const { key, destination } of uses(file, source, contracts)) {
				previousUses.add(`${owner(file, false)}:${key}`);
				if (destination.startsWith(`${consumer}::`)) {
					continue;
				}
				const used = dependencies.get(consumer) ?? new Map<string, Set<string>>();
				const values = used.get(key) ?? new Set<string>();
				values.add(destination);
				used.set(key, values);
				dependencies.set(consumer, used);
				published.add(destination);
			}
		}
	}
	if (contracts.size > 0) {
		collectDependencies();
	}
	function publish() {
		for (const { file, key, destination, annotation } of contracts.values()) {
			if (!splits.has(key) || key === destination) {
				continue;
			}
			const name = destination.split("::")[1];
			if (annotation === file) {
				const original = `"${key.slice(key.indexOf("::") + 2)}"`;
				if (name !== undefined && (files.get(file) ?? "").split(original).length === 2) {
					reference("Modulith interface", file, key, original, `"${name}"`);
				} else {
					reference("Modulith interface", file, key);
				}
				continue;
			}
			if (!published.has(destination)) {
				continue;
			}
			const path = target(file).slice(0, target(file).lastIndexOf("/")) + info;
			const generated = move.create?.get(path);
			if (target(annotation) === path && destination.endsWith(key.slice(key.indexOf("::")))) {
				continue;
			}
			if (
				generated === undefined ||
				name === undefined ||
				(generated.includes("NamedInterface") && !generated.includes(`NamedInterface("${name}")`))
			) {
				reference("Modulith split package", path, destination);
			} else if (!generated.includes("NamedInterface")) {
				move.create?.set(
					path,
					`@org.springframework.modulith.NamedInterface("${name}")\n${generated}`,
				);
				reference("Modulith split package", path, destination, destination, destination);
			}
		}
	}
	publish();
	const handled = new Map<string, Set<string>>();
	function updateModule(file: string) {
		const source = files.get(file) ?? "";
		const consumer = relative(target(file));
		const allowed = dependenciesList.exec(source)?.[2];
		if (allowed === undefined) {
			return;
		}
		const keys = allowedKeys(allowed);
		const used = dependencies.get(consumer);
		const replacements = new Map<string, string[]>();
		const selfGrant = (key: string) => move.modules.get(key)?.startsWith(`${consumer}::`) === true;
		for (const key of keys) {
			if (retained.has(key)) {
				replacements.set(key, [key]);
			} else if (splits.has(key)) {
				replacements.set(key, [...(used?.get(key) ?? [])].toSorted());
			} else if (previousUses.has(`${relative(file)}:${key}`) && used?.has(key) !== true) {
				// The last consumer left after the interface split. Only retire an existing grant.
				replacements.set(key, []);
			} else if (selfGrant(key)) {
				replacements.set(key, []);
			}
		}
		function includeImplicitUses() {
			// An OPEN module also has callers that used its base name. A sibling
			// inside the old module needed no permission to use its own interface.
			for (const [key, values] of used ?? []) {
				if (!splits.has(key) || keys.includes(key)) {
					continue;
				}
				const parent = key.split("::")[0];
				const module = modules.find((m) => relative(m) === parent);
				const own = parent === consumer;
				const open =
					module !== undefined &&
					/\bApplicationModule\.Type\.OPEN\b/u.test(files.get(module) ?? "");
				const anchor = own ? keys[0] : parent;
				if (anchor === undefined || !keys.includes(anchor) || (!own && !open)) {
					continue;
				}
				const list = replacements.get(anchor) ?? [move.modules.get(anchor) ?? anchor];
				for (const value of values) {
					if (value !== key && !list.includes(value)) {
						list.push(value);
					}
				}
				replacements.set(anchor, list);
			}
		}
		includeImplicitUses();
		handled.set(file, new Set(replacements.keys()));
		for (const [key, values] of replacements) {
			const token = `"${key}"`;
			if (source.split(token).length !== 2) {
				reference("Modulith dependency", file, key);
			} else if (values.length > 0) {
				reference("Modulith dependency", file, key, token, grants(source, token, values));
			} else if (allowed.includes(`${token},`)) {
				reference("Modulith unused dependency", file, key, `${token},`, "");
			} else if (keys.length === 1 || selfGrant(key)) {
				reference("Modulith unused dependency", file, key, token, "");
			} else {
				reference("Modulith unused dependency", file, key);
			}
		}
	}
	for (const file of remaining) {
		updateModule(file);
	}
	const carry = mentorEvidence(files, move.paths);
	if (carry) {
		reference("Modulith evidence", mentor, "Mentor", carry.anchor, carry.replacement);
	}
	return handled;
}
