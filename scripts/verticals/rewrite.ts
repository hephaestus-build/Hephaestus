import { type Move, packageName, root, type Sources, typeName } from "./plan.ts";
import { listenerIds } from "./publications.ts";
import { javaTokens } from "./references.ts";
import { isStore, tableOwners } from "./store.ts";

const header =
	/^package [\w.]+;\r?\n(?<imports>(?:[\t ]*\r?\n|import (?:static )?[\w.$]+;\r?\n)*)/mu;
const qualifiedType = String.raw`\bde\.tum\.cit\.aet\.hephaestus(?:\.[a-z]\w*)*\.[A-Z]\w*`;

// The order is the one that Spotless checks, so a feature branch and the moved tree differ only where the feature
// changed an import.
export function sortImports(lines: Iterable<string>) {
	const sorted = [...new Set(lines)]
		.map((line) => line.slice(0, -1))
		.toSorted()
		.map((line) => `${line};\n`);
	return [true, false]
		.map((statics) =>
			sorted.filter((line) => line.startsWith("import static ") === statics).join(""),
		)
		.filter(Boolean)
		.join("\n");
}

// One pass, so a replacement never becomes the input of another one.
function substitute(file: string, source: string, changes: Sources, types: Sources) {
	const keys = [...changes.keys()].toSorted((a, b) => b.length - a.length);
	const info = file.endsWith("/package-info.java");
	const patterns = keys.map((key) => {
		// A dot before a short name makes it a part of another name. A full name can follow a property prefix.
		const start = key.startsWith(`${root}.`) ? String.raw`(?<![\w$])` : String.raw`(?<![\w$.])`;
		const token = `${/^\w/u.test(key) ? start : ""}${RegExp.escape(key)}${String.raw`(?![\w$])`}`;
		// A grant that disappears takes its line with it.
		return info && changes.get(key) === ""
			? String.raw`(?<=^|\n)[\t ]*${token}[\t ]*\r?\n|${token}`
			: token;
	});
	const pattern = new RegExp(
		[...(types.size > 0 ? [qualifiedType] : []), ...patterns].join("|"),
		"gu",
	);
	return patterns.length === 0 && types.size === 0
		? source
		: source.replaceAll(
				pattern,
				(match) => types.get(match) ?? changes.get(match) ?? changes.get(match.trim()) ?? match,
			);
}

// A class can name another class of its package without an import. It needs one when the two separate. Prose and data
// name no class, but a documentation link does.
function namedSiblings(source: string) {
	const code = source.replaceAll(javaTokens, (token) =>
		token.startsWith("/**")
			? (token.match(/\{@link(?:plain)?\s+[^}]*\}|@(?:see|throws)\s+\S+/gu) ?? [])
					.join(" ")
					.replaceAll(/#\w+/gu, " ")
			: " ",
	);
	return new Set(code.match(/(?<![\w$.])[A-Z]\w*/gu));
}

const imports = (block = ""): string[] => block.match(/^import .*;$/gmu) ?? [];

function java(file: string, source: string, move: Move, declared: ReadonlySet<string>) {
	const changes = new Map<string, string>([
		...(move.names.edits.get(file) ?? []),
		...[...listenerIds(file, source)].map((id) => [`"${id}"`, `"${id}"`] as const),
	]);
	const text = substitute(file, source, changes, move.types);
	const before = header.exec(source);
	const after = header.exec(text);
	if (!before || !after) {
		return text;
	}
	const pkg = packageName(move.paths.get(file) ?? file);
	const bound = new Set(
		imports(before.groups?.imports)
			.filter((line) => !line.startsWith("import static "))
			.map((line) => line.slice(line.lastIndexOf(".") + 1, -1)),
	);
	const body = source.slice(before.index + before[0].length);
	const lines = imports(after.groups?.imports);
	for (const simple of namedSiblings(source.slice(0, before.index) + body)) {
		const old = `${packageName(file)}.${simple}`;
		if (!bound.has(simple) && declared.has(old)) {
			lines.push(`import ${move.types.get(old) ?? old};`);
		}
	}
	// Java needs no import of a class in the same package. An import of a nested type stays.
	const sibling = new RegExp(String.raw`^import ${RegExp.escape(pkg)}\.[A-Z]\w*;$`, "u");
	const block = sortImports(lines.filter((line) => !sibling.test(line)));
	const rest = text.slice(after.index + after[0].length);
	// The imports of a package description can end the file.
	const gap = rest !== "" && (block !== "" || after.groups?.imports !== "");
	return [
		text.slice(0, after.index),
		`package ${pkg};\n`,
		...(block === "" ? [] : ["\n", block]),
		...(gap ? ["\n"] : []),
		rest,
	].join("");
}

/** The tree after the move. The proof computes its expectation apart from this pass. */
export function rewrite(files: Sources, move: Move) {
	const declared = new Set(
		[...files.keys()].filter((file) => file.endsWith(".java")).map(typeName),
	);
	const result = new Map<string, string>();
	for (const [file, source] of files) {
		if (move.dropped.has(file)) {
			continue;
		}
		const changes = move.names.edits.get(file);
		if (isStore(file) || file === tableOwners) {
			result.set(file, changes?.get(source) ?? source);
		} else if (file.endsWith(".java")) {
			result.set(move.paths.get(file) ?? file, java(file, source, move, declared));
		} else {
			result.set(file, changes ? substitute(file, source, changes, new Map()) : source);
		}
	}
	for (const [file, source] of move.create) {
		result.set(file, source);
	}
	return result;
}
