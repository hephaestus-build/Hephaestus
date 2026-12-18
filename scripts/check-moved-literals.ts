import { globSync, readFileSync } from "node:fs";

import { relativeArchitectureType } from "./verticals/architecture.ts";
import {
	mappedOwner,
	destination,
	main,
	root,
	type Sources,
	testRoot,
	typeName,
} from "./verticals/plan.ts";
import { listeners } from "./verticals/publications.ts";

// These persisted keys survive a package move. The inventory and listener tests
// check their exact values.
function fixedKey(
	file: string,
	target: string,
	type: string,
	value: string,
	source: string,
	index: number,
) {
	const prefix = source.slice(0, index);
	if (value === `${type}.challenge` && type === `${root}.core.auth.mcp.McpGrantGuard`) {
		return target === file && /private static final String CHALLENGE\s*=\s*$/u.test(prefix);
	}
	return [...listeners(file, source)].some(
		(listener) =>
			listener?.index === index &&
			listener.stable === value &&
			listener.pinned !== undefined &&
			((target === file && listener.pinned.handler.startsWith(`${type}.`)) ||
				(listener.pinned.event.split("$")[0] === type &&
					listener.event.split("$")[0] === typeName(target))),
	);
}

function movedTarget(files: Sources, old: string) {
	const path = `${old.slice(root.length + 1).replaceAll(".", "/")}.java`;
	for (const [scope, dir] of [
		["java", main],
		["test", testRoot],
	] as const) {
		const owner = mappedOwner(scope, path);
		if (owner === null || !owner.startsWith("owner:")) {
			continue;
		}
		const target = dir + destination(owner.slice(6), path);
		if (files.has(target)) {
			return target;
		}
	}
	return null;
}

export function staleLiterals(files: Sources) {
	const failures: string[] = [];
	const types = new Set([...files.keys()].map(typeName));
	for (const [file, source] of files) {
		const architecture =
			file.includes("/architecture/") || /Arch(?:itecture)?Test\.java$/u.test(file);
		if (!architecture && !source.includes(`${root}.`)) {
			continue;
		}
		for (const literal of source.matchAll(
			/\/\/[^\n]*|\/\*[\s\S]*?\*\/|'(?:[^'\\\n]|\\.)'|"""[\s\S]*?"""|"(?:[^"\\\n]|\\.)*"/gu,
		)) {
			const text = literal[0];
			if (!text.startsWith('"')) {
				continue;
			}
			const relative = architecture ? relativeArchitectureType(text.slice(1, -1)) : undefined;
			const qualified =
				relative !== undefined && !relative.startsWith(`${root}.`) ? `${root}.${relative}` : text;
			for (const match of qualified.matchAll(
				/\bde\.tum\.cit\.aet\.hephaestus(?:\.[a-z]\w*)+\.[A-Z]\w*/gu,
			)) {
				const old = match[0];
				if (types.has(old)) {
					continue;
				}
				const target = movedTarget(files, old);
				if (
					target === null ||
					fixedKey(file, target, old, text.slice(1, -1), source, literal.index)
				) {
					continue;
				}
				const line = source.slice(0, literal.index + match.index).split("\n").length;
				failures.push(`${file}:${String(line)} references ${old}. Use ${typeName(target)}`);
			}
		}
	}
	return failures;
}

if (import.meta.main) {
	const files = new Map(
		globSync([`${main}**/*.java`, `${testRoot}**/*.java`]).map((file) => [
			file,
			readFileSync(file, "utf8"),
		]),
	);
	const failures = staleLiterals(files);
	if (failures.length > 0) {
		throw new Error(failures.join("\n"));
	}
	console.log("No stale Java class names in production or test literals.");
}
