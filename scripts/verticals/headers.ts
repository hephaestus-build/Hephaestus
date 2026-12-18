import path from "node:path";
import { stringify } from "yaml";
import { type Move, packageName, projectPath, type Sources } from "./plan.ts";

// ChangeType can leave an import of a nested type on its old outer class.
// A file the Java parser cannot print identically stays at its original path.
// Use OpenRewrite text and file recipes on those headers only. The independent
// proof still checks every binding and every remaining byte before application.
export function headerRecipe(result: Sources, move: Move) {
	const sources = new Map<string, string>();
	const recipeList: Record<string, object>[] = [];
	const destinations = new Set(move.types.values());
	for (const [file, source] of result) {
		if (!file.endsWith(".java")) {
			continue;
		}
		const target = move.paths.get(file) ?? file;
		const pkg = packageName(target);
		const filePattern = projectPath(file);
		const replace = (find: string, replacement: string) => {
			sources.set(file, source);
			recipeList.push({
				"org.openrewrite.text.FindAndReplace": {
					filePattern,
					find,
					replace: replacement.replaceAll("$", String.raw`\$`),
					caseSensitive: true,
					regex: true,
				},
			});
		};
		if (target !== file) {
			if (result.has(target)) {
				throw new Error(`Duplicate Java destination ${target}`);
			}
			replace(String.raw`(?m)^package \Q${packageName(file)}\E;`, `package ${pkg};`);
		}
		const header =
			/^package [\w.]+;\r?\n(?:[\t ]*\r?\n|import (?:static )?[\w.$]+;\r?\n)*/mu.exec(
				source,
			)?.[0] ?? "";
		for (const match of header.matchAll(
			/^import (?<modifier>static )?(?<outer>(?:[a-z]\w*\.)+[A-Z]\w*)(?<tail>[\w.$]*);/gmu,
		)) {
			const [line, modifier, outer, tail] = match;
			if (outer === undefined) {
				continue;
			}
			const next = move.types.get(outer) ?? outer;
			if (
				modifier === undefined &&
				tail === "" &&
				destinations.has(next) &&
				next.slice(0, next.lastIndexOf(".")) === pkg
			) {
				replace(String.raw`(?m)^\Q${line}\E\r?\n`, "");
			} else if (outer !== next) {
				replace(String.raw`(?m)^\Q${line}\E`, `import ${modifier ?? ""}${next}${tail ?? ""};`);
			}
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
