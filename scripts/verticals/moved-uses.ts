import { code, uses } from "./interfaces.ts";
import { main, packageName, root, type Sources, typeName } from "./paths.ts";
import { javaTokens } from "./references.ts";
import { storeEntry, TABLE } from "./store.ts";

// The lists of one group count the same dependency in the same way, so a count on the base binds each of them.
const groups = [
	["hidden-types.txt", "moved-repository-uses.txt"],
	["legacy-entity-uses.txt", "moved-entity-uses.txt"],
	["moved-meter-names.txt"],
	["private-scm-review-members.txt", "legacy-scm-members.txt"],
];

// These lists name a use once and write no count.
const uncounted = new Set([
	"moved-meter-names.txt",
	"private-scm-review-members.txt",
	"legacy-scm-members.txt",
	"mentor-provider-names.txt",
]);

/** The lists that can take a use which a package move exposes: both sides were in one module, or one was open. */
export function canExpose(name: string) {
	return (
		name !== "legacy-entity-uses.txt" &&
		(groups.some((group) => group.includes(name)) ||
			name.endsWith("-table-reads.txt") ||
			name === "mentor-provider-names.txt" ||
			name === "moved-spi-implementations.txt" ||
			name === "moved-mentor-packages.txt")
	);
}

function within(name: string, parents: Iterable<string>) {
	return [...parents].some((parent) => name === parent || name.startsWith(`${parent}.`));
}

function keys(list = "") {
	return list.split("\n").flatMap((line) => storeEntry(line) ?? []);
}

/**
 * The uses that the base sources already have, for a change that moves classes. `moved` maps each old path to its new
 * path, `lists` has the base lists with their new names, `present` has the production paths of the checkout, and
 * `read` gives the text of one of them.
 */
export function movedUses(
	files: Sources,
	moved: Sources,
	lists: (name: string) => string | undefined,
	present: () => Iterable<string>,
	read: (file: string) => string | undefined,
) {
	const earlier = new Map([...moved].map(([from, to]) => [to, from]));
	function before(file: string) {
		const old = earlier.get(file) ?? file;
		return files.has(old) ? old : undefined;
	}
	const source = (type: string) =>
		type.startsWith(`${root}.`)
			? before(
					`${main}${(type.split("$")[0] ?? "").slice(root.length + 1).replaceAll(".", "/")}.java`,
				)
			: undefined;

	/** Each simple name that a source imports, with its full name. */
	function imports(text: string) {
		return new Map(
			[...code(text).matchAll(/\bimport\s+(?:static\s+)?(?<name>[\w.]+);/gu)].map((match) => {
				const name = match.groups?.name ?? "";
				return [name.slice(name.lastIndexOf(".") + 1), name];
			}),
		);
	}

	/** The name that an imported type or member had on the base. */
	function former(name: string) {
		const type = /^(?:[a-z]\w*\.)+[A-Z]\w*/u.exec(name)?.[0] ?? name;
		const file = source(type);
		return file === undefined ? name : typeName(file) + name.slice(type.length);
	}

	/** Whether the move changed only the package and the imports of a class, so it can hold no new use. */
	function sameCode(file: string) {
		const body = (text: string) =>
			code(text)
				.replaceAll(/\b(?:package|import)\s[^;]+;/gu, "")
				.replaceAll(/\s+/gu, "");
		const old = files.get(file) ?? "";
		const now = read(moved.get(file) ?? file);
		if (now === undefined || body(now) !== body(old)) {
			return false;
		}
		const imported = imports(old);
		return [...imports(now)].every(
			([simple, name]) =>
				former(name) === (imported.get(simple) ?? `${packageName(file)}.${simple}`),
		);
	}

	function classUse(name: string, key: string, count: number) {
		// The member lists write names below the root package.
		const [left = "", right = "", ...rest] = key
			.split(" -> ")
			.map((type) => (type.startsWith(`${root}.`) ? type : `${root}.${type}`));
		const caller = source(left);
		const used = source(right);
		if (rest.length > 0 || caller === undefined || used === undefined) {
			return false;
		}
		const counts = (groups.find((group) => group.includes(name)) ?? []).flatMap((list) =>
			keys(lists(list)).filter((entry) => entry.key === key),
		);
		return (
			(moved.has(caller) || moved.has(used)) &&
			counts.every((entry) => count <= entry.count) &&
			(uses(caller, files.get(caller) ?? "", new Map([[typeName(used), used]])).size > 0 ||
				// An inferred type has no name in the source.
				(moved.has(caller) && sameCode(caller)))
		);
	}

	function tableRead(name: string, key: string, count: number) {
		const { type = "", table = "" } =
			/^[\w.]+ (?<type>[\w.$]+) reads (?<table>\w+) of [\w.]+$/u.exec(key)?.groups ?? {};
		const reader = source(type);
		if (reader === undefined) {
			return false;
		}
		// JPQL can name the entity instead of the table. The projected lists already identify
		// the reader, the table and its owner, and bound the count across a change of list.
		const previous = [
			"legacy-native-table-reads.txt",
			"split-native-table-reads.txt",
			"moved-table-reads.txt",
		]
			.flatMap((list) => keys(lists(list)))
			.find((entry) => entry.key === key);
		if (previous !== undefined) {
			return name === "moved-table-reads.txt" && moved.has(reader) && count <= previous.count;
		}
		const strings = [...(files.get(reader) ?? "").matchAll(javaTokens)]
			.map(([token]) => token)
			.filter((token) => token.startsWith('"'));
		const mapped = () =>
			[...moved.keys()].some((file) =>
				[...(files.get(file) ?? "").matchAll(TABLE)].some((match) => match.groups?.table === table),
			);
		return (
			strings.some((text) => new RegExp(String.raw`\b${table}\b`, "u").test(text)) &&
			(moved.has(reader) || mapped())
		);
	}

	/** A moved class that keeps its code also keeps the contracts that it implements. */
	function implementation(key: string) {
		const file = source(
			/^(?<type>\S+) implements SPI but is not in adapter package$/u.exec(key)?.groups?.type ?? "",
		);
		return file !== undefined && moved.has(file) && sameCode(file);
	}

	/** A type or a field of a moved class that had this name before: `type a.B$C` or `field a.B$C#d`. */
	function declared(key: string) {
		const { type = "", field } =
			/^(?:type|field) (?<type>[\w.$]+)(?:#(?<field>\w+))?$/u.exec(key)?.groups ?? {};
		const file = source(type);
		const name = field ?? type.split(/[.$]/u).at(-1);
		return (
			file !== undefined &&
			moved.has(file) &&
			name !== undefined &&
			new RegExp(String.raw`\b${name}\b`, "u").test(code(files.get(file) ?? ""))
		);
	}

	function arrival(name: string) {
		const listed = keys(lists("moved-mentor-packages.txt")).map((entry) => entry.key);
		const relative = (file: string) => typeName(file).slice(root.length + 1);
		const below = [...present()].filter(
			(file) => !file.endsWith("/package-info.java") && within(relative(file), [name]),
		);
		return (
			below.length > 0 &&
			below.every((file) => {
				const old = before(file);
				return (
					old !== undefined &&
					(packageName(old).split(".")[root.split(".").length] !== "mentor" ||
						within(relative(old), listed))
				);
			})
		);
	}

	/**
	 * Whether the base has this use. A count is a number of bytecode sites, which no source proves, so the line must
	 * write it and it cannot exceed a count on the base; the architecture tests compare it with the compiled classes.
	 */
	return (name: string, key: string, count: number, counted: boolean) => {
		if (name === "moved-mentor-packages.txt") {
			return arrival(key);
		}
		if (name === "mentor-provider-names.txt") {
			return declared(key);
		}
		if (name === "moved-spi-implementations.txt") {
			return counted && implementation(key);
		}
		return (
			(counted || uncounted.has(name)) &&
			(name.endsWith("-table-reads.txt") ? tableRead(name, key, count) : classUse(name, key, count))
		);
	};
}
