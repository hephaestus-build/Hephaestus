import { mentor, mentorEvidence } from "./interfaces.ts";
import { projectedDescriptor, nestedGrant } from "./nested.ts";
import { type Move, packageName, root, type Sources, typeName } from "./plan.ts";
import { migrationPath } from "./publication-migration.ts";
import { publications } from "./publications.ts";
import { javadocLinks, referenceExpression } from "./references.ts";
import { isStore, projectStores, storeText, tableOwners } from "./store.ts";
import { sourcePath } from "./tracked.ts";

// Compare headers only where Java permits them. A line in a text block that
// happens to look like an import is application data.
function header(source: string) {
	const declaration = /^package (?<pkg>[\w.]+);\r?\n/mu.exec(source);
	if (!declaration) {
		return;
	}
	const start = declaration.index + declaration[0].length;
	const imports =
		/^(?:[\t ]*\r?\n|import (?:static )?[\w.$]+;\r?\n)*/u.exec(source.slice(start))?.[0] ?? "";
	return {
		pkg: declaration.groups?.pkg,
		imports: imports.split(/\r?\n/u).filter((line) => line.startsWith("import ")),
		body: source.slice(0, declaration.index) + source.slice(start + imports.length),
	};
}

function remap(name: string, move: Move) {
	const match = /^(?<type>[\w.]+?\.[A-Z][\w$]*)/u.exec(name)?.groups?.type;
	if (match === undefined) {
		return name;
	}
	return (move.types.get(match) ?? match) + name.slice(match.length);
}

type Header = NonNullable<ReturnType<typeof header>>;

function importsMatch(before: Header, after: Header, move: Move, declared: ReadonlySet<string>) {
	const expected = new Set(
		before.imports.map((line) =>
			line.replace(/(?<name>[\w.$]+);$/u, (_, name: string) => `${remap(name, move)};`),
		),
	);
	// A missing import is also a change. Check the original body independently
	// of the binding recipes. Exclude comments, string data and qualified names.
	const code = before.body.replaceAll(
		/"""[\s\S]*?"""|"(?:[^"\\\n]|\\.)*"|\/\*[\s\S]*?\*\/|\/\/[^\n]*/gu,
		"",
	);
	const explicit = new Set(before.imports.map((line) => line.slice(line.lastIndexOf(".") + 1, -1)));
	for (const simple of new Set(code.match(/(?<![\w$.])[A-Z]\w*/gu))) {
		const old = `${before.pkg ?? ""}.${simple}`;
		if (!declared.has(old) || explicit.has(simple)) {
			continue;
		}
		const target = remap(old, move);
		if (target !== `${after.pkg ?? ""}.${simple}`) {
			expected.add(`import ${target};`);
		}
	}
	if (new Set(after.imports).size !== after.imports.length) {
		return false;
	}
	for (const line of after.imports) {
		if (expected.delete(line)) {
			continue;
		}
		// Splitting a package makes a previously implicit type reference explicit.
		// Static imports and unrelated types cannot enter through this exception.
		const name = /^import (?<name>[\w.]+);$/u.exec(line)?.groups?.name;
		if (name === undefined) {
			return false;
		}
		const simple = name.slice(name.lastIndexOf(".") + 1);
		const old = `${before.pkg ?? ""}.${simple}`;
		if (
			!declared.has(old) ||
			remap(old, move) !== name ||
			name === `${after.pkg ?? ""}.${simple}` ||
			!new RegExp(String.raw`\b${simple}\b`, "u").test(before.body)
		) {
			return false;
		}
	}
	return expected.size === 0;
}

const literalOrName = /"[.\w$*:-]+",?|\bde\.tum\.cit\.aet\.hephaestus(?:\.[\w$]+)+/gu;
const metadataToken = new RegExp(
	String.raw`${referenceExpression.source}|${sourcePath.source}|"[\w.]+" to "[\d.]+"|(?<=")[\w/]+\.java|${literalOrName.source}`,
	"gu",
);

// Compare literal changes against the old tree. No recipe, patch or rename
// similarity score is input to this proof.
function metadata(file: string, body: string, move: Move) {
	const changes = move.names.edits.get(file);
	if (!changes) {
		return body;
	}
	function replace(value: string) {
		const comma = value.endsWith(",") ? "," : "";
		const token = comma ? value.slice(0, -1) : value;
		const quoted = token.startsWith('"') && token.endsWith('"');
		const key = quoted ? token.slice(1, -1) : token;
		const name = changes?.get(key);
		return (changes?.get(token) ?? (quoted && name !== undefined ? `"${name}"` : token)) + comma;
	}
	const input = file.endsWith("/package-info.java")
		? body.replaceAll(/^[\t ]*"[\w.:-]+",?[\t ]*\r?\n/gmu, (line) =>
				changes.get(line.trim()) === "" ? "" : line,
			)
		: body;
	return input.replaceAll(
		metadataToken,
		(value) => changes.get(value) ?? value.replaceAll(literalOrName, replace),
	);
}

// Print an untruncated hunk even when a file contains several independent edits.
function difference(file: string, left: string, right: string, expected = left) {
	const before = (left === right ? expected : left).split("\n");
	const after = right.split("\n");
	let first = 0;
	while (first < before.length && before[first] === after[first]) {
		first += 1;
	}
	while (before.length > first && after.length > first && before.at(-1) === after.at(-1)) {
		before.pop();
		after.pop();
	}
	return [
		`${file} @ ${first + 1}`,
		...before.slice(first).map((line) => `-${line}`),
		...after.slice(first).map((line) => `+${line}`),
	].join("\n");
}

function qualifiedReferences(file: string, body: string, move: Move) {
	const expected = javadocLinks(metadata(file, body, move), move.types);
	// Source references must follow their types. A parser can also update
	// qualified names in documentation, which still belong in the remainder.
	const qualified = expected.replaceAll(
		/"""[\s\S]*?"""|"(?:[^"\\\n]|\\.)*"|\/\*[\s\S]*?\*\/|\/\/[^\n]*|\bde\.tum\.cit\.aet\.hephaestus(?:\.[\w$]+)+/gu,
		(name) => remap(name, move),
	);
	const withDocs = qualified.replaceAll(
		/"""[\s\S]*?"""|"(?:[^"\\\n]|\\.)*"|\/\*[\s\S]*?\*\/|\/\/[^\n]*/gu,
		(part) =>
			part.startsWith("/")
				? part.replaceAll(/\bde\.tum\.cit\.aet\.hephaestus(?:\.[\w$]+)+/gu, (name) =>
						remap(name, move),
					)
				: part,
	);

	return { qualified, withDocs };
}

function externalFile(file: string, source: string, move: Move, stores: Sources) {
	if (isStore(file)) {
		return stores.get(file) ?? storeText(source);
	}
	if (file === tableOwners) {
		return stores.get(file) ?? source;
	}
	const edits = move.names.edits.get(file);
	if (!edits) {
		return source;
	}
	return source
		.split("\n")
		.map((line) => edits.get(line) ?? metadata(file, line, move))
		.join("\n");
}

// Read nested permissions from the old declaration, independently of the
// planned literal edits. In particular, "item" alone cannot identify its owner.
function expectedDescriptor(file: string, source: string, move: Move, before: Sources) {
	if (!file.endsWith("/package-info.java")) {
		return source;
	}
	const carry = file === mentor ? mentorEvidence(before, move.paths) : undefined;
	const projected = projectedDescriptor(file, source, move.paths);
	const consumer = packageName(move.paths.get(file) ?? file).slice(root.length + 1);
	return (carry ? projected.replace(carry.anchor, carry.replacement) : projected).replace(
		/\ballowedDependencies\s*=\s*\{[^}]*\}/u,
		(list) =>
			list.replaceAll(
				/(?:^[\t ]*)?"(?<key>[\w.:-]+)",?(?:[\t ]*\r?\n)?/gmu,
				(token, key: string) => {
					const grant = nestedGrant(key, move.paths);
					if (grant === undefined) {
						return token;
					}
					return grant.startsWith(`${consumer}::`) ? "" : token.replace(key, grant);
				},
			),
	);
}

export function prove(before: Sources, after: Sources, move: Move) {
	const remainder: string[] = [];
	let ok = true;
	const extra = new Map(after);
	// Recompute expected stores from the original files. The proof and recipe share the projection rules.
	const stores = projectStores(before, move.paths);
	const declared = new Set(
		[...before.keys()].filter((file) => file.endsWith(".java")).map(typeName),
	);
	for (const [file, source] of before) {
		const target = move.paths.get(file) ?? file;
		const result = extra.get(target);
		extra.delete(target);
		if (result === undefined) {
			ok = false;
			remainder.push(`missing ${target} (from ${file})`);
			continue;
		}
		if (!file.endsWith(".java") || file === tableOwners) {
			const expected = externalFile(file, source, move, stores);
			if (expected !== (isStore(file) ? storeText(result) : result)) {
				ok = false;
			}
			if (source !== result || move.names.edits.has(file)) {
				remainder.push(`external name ${difference(file, source, result, expected)}`);
			}
			continue;
		}
		const projected = expectedDescriptor(file, source, move, before);
		const left = header(projected);
		const right = header(result);
		if (
			!left ||
			!right ||
			left.pkg !== packageName(file) ||
			right.pkg !== packageName(target) ||
			!importsMatch(left, right, move, declared)
		) {
			ok = false;
			remainder.push(`unexpected header or file change ${difference(target, source, result)}`);
			continue;
		}
		const { qualified, withDocs } = qualifiedReferences(file, left.body, move);
		if (qualified !== right.body && withDocs !== right.body) {
			ok = false;
			remainder.push(`unexpected ${difference(target, left.body, right.body, qualified)}`);
		} else if (projected !== source) {
			remainder.push(`review ${difference(target, source, result)}`);
		} else if (left.body !== right.body) {
			remainder.push(`review ${difference(target, left.body, right.body)}`);
		}
	}
	const additions = proveAdditions(before, move, extra);
	return {
		ok: ok && additions.ok,
		remainder: [...remainder, ...additions.remainder],
		excluded: additions.excluded,
	};
}

function proveAdditions(before: Sources, move: Move, extra: Map<string, string>) {
	const { change, blocked, excluded } = publications(before, move);
	const remainder = [...blocked];
	let ok = blocked.length === 0;
	for (const [file, source] of move.create) {
		if (extra.get(file) !== source) {
			ok = false;
		}
		remainder.push(`package metadata ${difference(file, "", extra.get(file) ?? "<missing>")}`);
		extra.delete(file);
	}
	if (change) {
		const file = migrationPath(change.file, extra.keys());
		if (extra.get(file) === change.xml) {
			remainder.push(`verified event_publication migration ${file}`);
		} else {
			ok = false;
			remainder.push(
				`unexpected publication migration ${difference(file, change.xml, extra.get(file) ?? "<missing>")}`,
			);
		}
		extra.delete(file);
	}
	for (const [file, source] of extra) {
		ok = false;
		remainder.push(`unexpected new file ${difference(file, "", source)}`);
	}
	return { ok, remainder, excluded };
}
