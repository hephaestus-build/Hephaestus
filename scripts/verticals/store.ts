import {
	application,
	javaRoot,
	main,
	packageName,
	root,
	type Sources,
	testRoot,
	typeName,
} from "./paths.ts";

export const BASELINE_DIRECTORY = `${application}src/test/resources/architecture`;
/** Unexplained entries may only shrink. Other lists have their own approval rules. */
export const DEBT_MARKER = "# debt: shrink-only";

export function isStore(file: string) {
	return file.startsWith(`${BASELINE_DIRECTORY}/`) && file.endsWith(".txt");
}

export function storeText(body: string) {
	return body.replaceAll("\r\n", "\n");
}

export function isDebt(source: string) {
	return source.split("\n", 1)[0]?.trim() === DEBT_MARKER;
}

export function isFrozenScm(name: string) {
	return name === "private-scm-review-members.txt" || name === "legacy-scm-members.txt";
}

// LegacyBoundaryBaseline separates a reason with " |". A field name can contain a literal #.
export function storeEntry(raw: string) {
	const line = raw.trim();
	if (line === "" || line.startsWith("#")) {
		return;
	}
	const separator = line.indexOf(" |");
	const entry = separator === -1 ? line : line.slice(0, separator).trimEnd();
	const reason = separator === -1 ? "" : line.slice(separator + 2).trim();
	const suffix = / x(?<count>\d+)$/u.exec(entry);
	const key = suffix === null ? entry : entry.slice(0, suffix.index);
	return { key, count: Number(suffix?.groups?.count ?? 1), reason };
}

function moduleOf(declarations: Set<string>, file: string) {
	const pkg = packageName(file).slice(root.length + 1);
	let parent = pkg;
	while (parent.includes(".") && !declarations.has(parent)) {
		parent = parent.slice(0, parent.lastIndexOf("."));
	}
	return parent;
}

export const TABLE =
	/@(?:Table|JoinTable|CollectionTable)\(\s*name\s*=\s*"(?:\\")?(?<table>\w+)(?:\\")?"/gu;

function javaCode(source: string) {
	return source.replaceAll(/\/\*[\s\S]*?\*\/|\/\/[^\n]*|"""[\s\S]*?"""/gu, "");
}

type MovedDescriptor = (file: string) => string;

const moduleAnnotation = /@(?:org\.springframework\.modulith\.)?ApplicationModule\b/u;

// TableOwnershipArchTest and ForeignKeyDirectionDatabaseTest name the module
// owning each table. A split can change that label without moving the reader.
function ownership(files: Sources, paths: Sources, descriptor?: MovedDescriptor) {
	const before = new Set<string>();
	const after = new Set<string>();
	const tables = new Map<string, Set<string>>();
	// Tables without a JPA type keep the owner assigned by the architecture test.
	const manual = javaCode(files.get(`${testRoot}architecture/TableOwners.java`) ?? "");
	const native =
		/\bNATIVE_TABLES\s*=\s*Map\.of\((?<entries>[^)]*)\)/u.exec(manual)?.groups?.entries ?? "";
	const nativeTables = new Map(
		[...native.matchAll(/"(?<table>\w+)"\s*,\s*"(?<owner>[\w.]+)"/gu)].map(([, name, module]) => [
			name,
			module,
		]),
	);
	for (const [file, source] of files) {
		if (!file.startsWith(main)) {
			continue;
		}
		const code = javaCode(source);
		if (file.endsWith("/package-info.java") && moduleAnnotation.test(code)) {
			before.add(packageName(file).slice(root.length + 1));
			// A former root can become an ordinary package of the destination module.
			const destination = paths.get(file);
			if (
				destination === undefined ||
				descriptor === undefined ||
				moduleAnnotation.test(javaCode(descriptor(destination)))
			) {
				after.add(packageName(destination ?? file).slice(root.length + 1));
			}
		}
		for (const match of code.matchAll(TABLE)) {
			const name = match.groups?.table ?? "";
			const entities = tables.get(name) ?? new Set<string>();
			entities.add(file);
			tables.set(name, entities);
		}
	}
	function owner(file: string, previous: string) {
		if (moduleOf(before, file) !== previous) {
			throw new Error(`Unexpected module ${previous} for ${file}`);
		}
		return moduleOf(after, paths.get(file) ?? file);
	}
	function table(name: string, previous: string) {
		const targets = new Set([...(tables.get(name) ?? [])].map((file) => owner(file, previous)));
		if (targets.size === 0 && nativeTables.get(name) === previous) {
			return previous;
		}
		const [target] = targets;
		if (targets.size !== 1 || target === undefined) {
			throw new Error(`Unresolved table owner: ${name} (${previous})`);
		}
		return target;
	}
	return { owner, table };
}

const qualified =
	/(?:(?<![\w$.])|(?<=\[L))de\.tum\.cit\.aet\.hephaestus\.(?:[a-z]\w*\.)*[A-Z]\w*/gu;

export function projectStores(files: Sources, paths: Sources, descriptor?: MovedDescriptor) {
	const changed = new Map<string, string>();
	if (paths.size === 0) {
		return changed;
	}
	const { owner, table } = ownership(files, paths, descriptor);
	function source(name: string) {
		const file = javaRoot + (name.endsWith(".java") ? name : `${name.replaceAll(".", "/")}.java`);
		if (!files.has(file)) {
			throw new Error(`Unresolved architecture entry: ${name}`);
		}
		return file;
	}
	function project(name: string, key: string) {
		if (isFrozenScm(name)) {
			const edge = key.split(" -> ");
			if (edge.length !== 2) {
				throw new Error(`Unresolved SCM link: ${key}`);
			}
			return edge
				.map((member) => {
					const outer = /^(?<outer>(?:[a-z]\w*\.)+[A-Z]\w*)(?:\$\w+)*$/u.exec(member)?.groups
						?.outer;
					if (outer === undefined) {
						throw new Error(`Unresolved SCM member: ${member}`);
					}
					const file = source(`${root}.${outer}`);
					return (
						typeName(paths.get(file) ?? file).slice(root.length + 1) + member.slice(outer.length)
					);
				})
				.join(" -> ");
		}
		if (name === "provider-coupling.txt") {
			const path = /^\S+\.java(?= )/u.exec(key)?.[0];
			if (path === undefined) {
				throw new Error(`Unresolved provider path: ${key}`);
			}
			const file = source(path);
			return (paths.get(file) ?? file).slice(javaRoot.length) + key.slice(path.length);
		}
		if (name === "legacy-foreign-keys.txt" || name === "split-foreign-keys.txt") {
			if (!/^\w+: \w+ \([\w.]+\) -> \w+ \([\w.]+\)$/u.test(key)) {
				throw new Error(`Unresolved foreign key: ${key}`);
			}
			return key.replaceAll(
				/(?<relation>\w+) \((?<old>[\w.]+)\)/gu,
				(_, relation: string, old: string) => `${relation} (${table(relation, old)})`,
			);
		}
		if (name === "legacy-native-table-reads.txt" || name === "split-native-table-reads.txt") {
			const match =
				/^(?<caller>[\w.]+) (?<type>[\w.]+) reads (?<relation>\w+) of (?<old>[\w.]+)$/u.exec(key);
			if (!match) {
				throw new Error(`Unresolved read: ${key}`);
			}
			const [, caller = "", type = "", relation = "", old = ""] = match;
			const file = source(type);
			return `${owner(file, caller)} ${typeName(paths.get(file) ?? file)} reads ${relation} of ${table(relation, old)}`;
		}
		return key.replaceAll(qualified, (type) => {
			const target = paths.get(source(type));
			return target === undefined ? type : typeName(target);
		});
	}
	for (const file of [...files.keys()].filter(isStore).toSorted()) {
		const body = storeText(files.get(file) ?? "");
		const name = file.slice(BASELINE_DIRECTORY.length + 1);
		// Nested vertical stores already use destination names. Scope declarations
		// and edge cuts belong to separate changes.
		if (name.includes("/") || (!isDebt(body) && name !== "workspace-agnostic-bypasses.txt")) {
			continue;
		}
		const seen = new Set<string>();
		const result = body
			.split("\n")
			.map((line) => {
				const entry = storeEntry(line);
				if (!entry) {
					return line;
				}
				const key = project(name, entry.key);
				if (seen.has(key)) {
					throw new Error(`${file}: duplicate architecture entry ${key}`);
				}
				seen.add(key);
				return line.replace(entry.key, () => key);
			})
			.join("\n");
		if (body !== result) {
			changed.set(file, result);
		}
	}
	return changed;
}
