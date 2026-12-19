import path from "node:path";
import { stringify } from "yaml";
import { type Move, packageName, projectPath, type Sources } from "./plan.ts";

function header(source: string) {
	return (
		/^package [\w.]+;\r?\n(?:[\t ]*\r?\n|import (?:static )?[\w.$]+;\r?\n)*/mu.exec(source)?.[0] ??
		""
	);
}

const outerType = /(?:[a-z]\w*\.)+[A-Z]\w*/u;

function imports(declaration: string) {
	return declaration.match(/^import .*;$/gmu) ?? [];
}

function redundantImport(
	line: string,
	origins: Sources,
	input: string,
	original: string,
	pkg: string,
) {
	const type = /^import (?<name>[\w.]+);/u.exec(line)?.groups?.name;
	if (type === undefined) {
		return false;
	}
	// A package split can add a sibling's import, but never a nested type's.
	// ChangePackage can give a nested type the package of a different owner.
	// The caller already kept every explicit binding from the original header.
	if (/\.[A-Z]\w*\.[A-Z]/u.test(type)) {
		return true;
	}
	const old = origins.get(type);
	const simple = type.slice(type.lastIndexOf(".") + 1);
	return (
		old !== undefined &&
		(old !== `${packageName(original)}.${simple}` ||
			type === `${pkg}.${simple}` ||
			!new RegExp(String.raw`\b${simple}\b`, "u").test(input))
	);
}

// ChangeType can import a transitive type or drop a static or Javadoc import.
// Retain the input bindings, including nested types. An added type from the
// recipe can only be necessary if it used to be a sibling of the caller.
// A file the Java parser cannot print identically stays at its original path.
// Use OpenRewrite text and file recipes on those headers only. The independent
// proof still checks every binding and every remaining byte before application.
export function headerRecipe(result: Sources, move: Move, before: Sources) {
	const sources = new Map<string, string>();
	const recipeList: Record<string, object>[] = [];
	const originals = new Map([...move.paths].map(([from, to]) => [to, from]));
	const origins = new Map([...move.types, ...move.bindings].map(([from, to]) => [to, from]));
	for (const [file, source] of result) {
		if (!file.endsWith(".java")) {
			continue;
		}
		const target = move.paths.get(file) ?? file;
		const pkg = packageName(target);
		const filePattern = projectPath(file);
		const replace = (find: string, replacement: string, capture = "") => {
			sources.set(file, source);
			recipeList.push({
				"org.openrewrite.text.FindAndReplace": {
					filePattern,
					find,
					replace: capture + replacement.replaceAll("$", String.raw`\$`),
					caseSensitive: true,
					regex: true,
				},
			});
		};
		if (target !== file && result.has(target)) {
			throw new Error(`Duplicate Java destination ${target}`);
		}
		const original = originals.get(target) ?? file;
		const input = before.get(original) ?? before.get(file);
		const current = header(source);
		if (input === undefined || !current) {
			continue;
		}
		const remap = (line: string) => line.replace(outerType, (name) => move.types.get(name) ?? name);
		const required = new Set(imports(header(input)).map(remap));
		// Avoid repeating entire import blocks in the recipe. A large move can
		// otherwise exceed the YAML reader's document limit. Anchor each change
		// to the declaration so an import in a text block stays untouched.
		const prefix = String.raw`(?m)^(package [\w.]+;\r?\n(?:[\t ]*\r?\n|import (?:static )?[\w.$]+;\r?\n)*?)`;
		for (const line of imports(current)) {
			const next = remap(line);
			if (!required.delete(next) && redundantImport(next, origins, input, original, pkg)) {
				replace(String.raw`${prefix}\Q${line}\E\r?\n`, "", "$1");
				continue;
			}
			if (next !== line) {
				replace(String.raw`${prefix}\Q${line}\E`, next, "$1");
			}
		}
		if (target !== file || required.size > 0) {
			const declaration = `package ${pkg};`;
			const eol = current.includes("\r\n") ? "\r\n" : "\n";
			const additions = required.size > 0 ? [eol, ...required].join(eol) : "";
			replace(String.raw`(?m)^\Qpackage ${packageName(file)};\E`, declaration + additions);
		}
		if (file !== target) {
			recipeList.push({
				"org.openrewrite.MoveFile": {
					fileMatcher: filePattern,
					moveTo: path.posix.relative(path.posix.dirname(file), path.posix.dirname(target)),
				},
			});
		}
	}
	return {
		sources,
		yaml: stringify(
			{
				type: "specs.openrewrite.org/v1beta/recipe",
				name: `build.hephaestus.Move.${move.owner}`,
				displayName: "Complete split headers",
				description: "Bind imports and declarations to moved types.",
				recipeList,
			},
			{ lineWidth: 0 },
		),
	};
}
