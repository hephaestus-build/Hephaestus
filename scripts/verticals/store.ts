import {
	application,
	frozenRoot,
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

function isScm(name: string) {
	return name === "private-scm-review-members.txt" || name === "legacy-scm-members.txt";
}

/** Lists that no reason can extend. An entry leaves when its cause is gone, and nothing takes its place. */
export function isFrozen(name: string) {
	return (
		isScm(name) ||
		name.startsWith("moved-") ||
		name === "hidden-types.txt" ||
		name === "published-types.txt" ||
		name === "open-modules.txt"
	);
}

/** The length of `split-foreign-keys.txt` before the ten-owner move exposed more keys. */
const SETTLED_KEYS = 10;

/**
 * Modules that declare each other have no lower module, so every new key between them needs an entry. Each one gives its
 * own reason. This ends when the list is back at its length before the ten-owner move. The total of every other list can
 * only shrink.
 */
export function acceptsNewReasons(name: string, total: number) {
	return name === "split-foreign-keys.txt" && total > SETTLED_KEYS;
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
	return { key, count: Number(suffix?.groups?.count ?? 1), counted: suffix !== null, reason };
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

export const tableOwners = `${testRoot}architecture/TableOwners.java`;

// Only the owner in a literal table/owner pair may change. The same label
// elsewhere in the test (including a table name) is not a module reference.
function nativeOwnership(files: Sources, resolve: (previous: string) => string) {
	const source = files.get(tableOwners);
	const tables = new Map<string, { previous: string; target: string }>();
	if (source === undefined) {
		return { tables, result: source };
	}
	const declarations = [
		...javaCode(source).matchAll(/\bNATIVE_TABLES\s*=\s*Map\.of\((?<entries>[^)]*)\)/gu),
	];
	const [declaration] = declarations;
	if (!declaration || declarations.length !== 1 || source.split(declaration[0]).length !== 2) {
		throw new Error("Unresolved native table declaration");
	}
	const entries = declaration.groups?.entries ?? "";
	const pair = /"(?<table>\w+)"(?<separator>\s*,\s*)"(?<owner>[\w.]+)"/gu;
	if (entries.trim() && !/^#(?:\s*,\s*#)*$/u.test(entries.trim().replaceAll(pair, "#"))) {
		throw new Error("Unresolved native table assignment");
	}
	const projected = entries.replaceAll(
		pair,
		(_, name: string, separator: string, previous: string) => {
			if (tables.has(name)) {
				throw new Error(`Duplicate native table: ${name}`);
			}
			const target = resolve(previous);
			tables.set(name, { previous, target });
			return `"${name}"${separator}"${target}"`;
		},
	);
	const result =
		entries === projected
			? source
			: source.replace(declaration[0], declaration[0].replace(entries, projected));
	return { tables, result };
}

// TableOwnershipArchTest and ForeignKeyDirectionDatabaseTest name the module
// owning each table. A split can change that label without moving the reader.
function ownership(files: Sources, paths: Sources, descriptor?: MovedDescriptor) {
	const before = new Set<string>();
	const after = new Set<string>();
	const tables = new Map<string, Set<string>>();
	const entityFiles = new Map<string, string>();
	for (const [file, source] of files) {
		if (!file.startsWith(main)) {
			continue;
		}
		const code = javaCode(source);
		if (file.endsWith("/package-info.java") && moduleAnnotation.test(code)) {
			before.add(packageName(file).slice(root.length + 1));
			// The plan knows no descriptor of the moved tree: there, the first package names the module. A checkout has the
			// descriptors, and a former root that kept its module annotation keeps its label.
			const destination = paths.get(file);
			if (
				descriptor !== undefined &&
				(destination === undefined || moduleAnnotation.test(javaCode(descriptor(destination))))
			) {
				after.add(packageName(destination ?? file).slice(root.length + 1));
			}
		}
		// JPQL uses the entity name, which can differ from both the table and the Java type.
		const annotation =
			/@(?:jakarta\.persistence\.)?Entity\b(?:\(\s*name\s*=\s*"(?<name>\w+)"\s*\))?/u.exec(code);
		if (annotation) {
			const name = annotation.groups?.name ?? typeName(file).split(".").at(-1) ?? "";
			if (name === "" || entityFiles.has(name)) {
				throw new Error(`Ambiguous entity owner: ${name}`);
			}
			entityFiles.set(name, file);
		}
		for (const match of code.matchAll(TABLE)) {
			const name = match.groups?.table ?? "";
			const entities = tables.get(name) ?? new Set<string>();
			entities.add(file);
			tables.set(name, entities);
		}
	}
	// A native table has no entity. Follow its module declaration, even if
	// some of the module's types move to a different owner.
	const native = nativeOwnership(files, (previous) => {
		const destination = paths.get(`${main}${previous.replaceAll(".", "/")}/package-info.java`);
		if (destination === undefined) {
			return previous;
		}
		const target = moduleOf(after, destination);
		// The module that receives a former root can be new in the change, so the checkout declares it.
		const declared = () =>
			descriptor === undefined ||
			after.has(target) ||
			moduleAnnotation.test(javaCode(descriptor(`${main}${target}/package-info.java`)));
		if (!before.has(previous) || !declared()) {
			throw new Error(`Unresolved native table owner: ${previous}`);
		}
		return target;
	});
	function owner(file: string, previous: string) {
		if (moduleOf(before, file) !== previous) {
			throw new Error(`Unexpected module ${previous} for ${file}`);
		}
		return moduleOf(after, paths.get(file) ?? file);
	}
	function table(name: string, previous: string) {
		const targets = new Set([...(tables.get(name) ?? [])].map((file) => owner(file, previous)));
		const assignment = native.tables.get(name);
		if (targets.size === 0 && assignment?.previous === previous) {
			return assignment.target;
		}
		const [target] = targets;
		if (targets.size !== 1 || target === undefined) {
			throw new Error(`Unresolved table owner: ${name} (${previous})`);
		}
		return target;
	}
	function entity(name: string, previous: string) {
		const file = entityFiles.get(name);
		if (file === undefined) {
			throw new Error(`Unresolved entity owner: ${name}`);
		}
		return owner(file, previous);
	}
	return { owner, table, entity, manual: native.result };
}

const qualified =
	/(?:(?<![\w$.])|(?<=\[L))de\.tum\.cit\.aet\.hephaestus\.(?:[a-z]\w*\.)*[A-Z]\w*/gu;

export function projectStores(files: Sources, paths: Sources, descriptor?: MovedDescriptor) {
	const changed = new Map<string, string>();
	if (paths.size === 0) {
		return changed;
	}
	const { owner, table, entity, manual } = ownership(files, paths, descriptor);
	if (manual !== undefined && manual !== files.get(tableOwners)) {
		changed.set(tableOwners, manual);
	}
	// A frozen migration never moves, so an entry keeps its name and the module that it gives for it.
	function frozen(name: string) {
		return files.has(
			`${frozenRoot}${name.endsWith(".java") ? name : `${name.replaceAll(".", "/")}.java`}`,
		);
	}
	function source(name: string) {
		const file = javaRoot + (name.endsWith(".java") ? name : `${name.replaceAll(".", "/")}.java`);
		if (!files.has(file)) {
			throw new Error(`Unresolved architecture entry: ${name}`);
		}
		return file;
	}
	function projectScm(key: string) {
		const edge = key.split(" -> ");
		if (edge.length !== 2) {
			throw new Error(`Unresolved SCM link: ${key}`);
		}
		return edge
			.map((member) => {
				const outer = /^(?<outer>(?:[a-z]\w*\.)+[A-Z]\w*)(?:\$\w+)*$/u.exec(member)?.groups?.outer;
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
	function projectRead(name: string, key: string) {
		const match =
			/^(?<caller>[\w.]+) (?<type>[\w.]+) reads (?<relation>\w+) of (?<old>[\w.]+)$/u.exec(key);
		if (!match) {
			throw new Error(`Unresolved read: ${key}`);
		}
		const [, caller = "", type = "", relation = "", old = ""] = match;
		const resolve = name === "moved-jpql-reads.txt" ? entity : table;
		if (frozen(type)) {
			return `${caller} ${type} reads ${relation} of ${resolve(relation, old)}`;
		}
		const file = source(type);
		return `${owner(file, caller)} ${typeName(paths.get(file) ?? file)} reads ${relation} of ${resolve(relation, old)}`;
	}
	function project(name: string, key: string) {
		if (isScm(name)) {
			return projectScm(key);
		}
		if (name.startsWith("provider-coupling")) {
			const path = /^\S+\.java(?= )/u.exec(key)?.[0];
			if (path === undefined) {
				throw new Error(`Unresolved provider path: ${key}`);
			}
			if (frozen(path)) {
				return key;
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
		// This list names a package or a class below the application package. A package stays: its classes carry no entry.
		if (name === "moved-mentor-packages.txt") {
			const target = paths.get(`${main}${key.replaceAll(".", "/")}.java`);
			return target === undefined ? key : typeName(target).slice(root.length + 1);
		}
		if (name.endsWith("-table-reads.txt") || name === "moved-jpql-reads.txt") {
			return projectRead(name, key);
		}
		return key.replaceAll(qualified, (type) => {
			if (frozen(type)) {
				return type;
			}
			const target = paths.get(source(type));
			return target === undefined ? type : typeName(target);
		});
	}
	// The gate reads only marked lists, and a list can shorten a name. Refuse each name that stays behind.
	const stale = new Set<string>();
	for (const [from] of paths) {
		if (from.startsWith(main) && from.endsWith(".java") && !files.has(paths.get(from) ?? from)) {
			stale.add(typeName(from).slice(root.length + 1));
		}
	}
	function refuseStale(file: string, body: string) {
		for (const line of body.split("\n")) {
			for (const [name] of (storeEntry(line)?.key ?? "").matchAll(/(?:[a-z]\w*\.)+[A-Z]\w*/gu)) {
				if (stale.has(name.startsWith(`${root}.`) ? name.slice(root.length + 1) : name)) {
					throw new Error(`${file} still names ${name} after the move`);
				}
			}
		}
	}
	for (const file of [...files.keys()].filter(isStore).toSorted()) {
		const body = storeText(files.get(file) ?? "");
		const name = file.slice(BASELINE_DIRECTORY.length + 1);
		// Nested vertical stores already use destination names. Scope declarations
		// and edge cuts belong to separate changes.
		if (name.includes("/")) {
			continue;
		}
		if (!isDebt(body) && name !== "workspace-agnostic-bypasses.txt") {
			refuseStale(file, body);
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
		refuseStale(file, result);
		if (body !== result) {
			changed.set(file, result);
		}
	}
	return changed;
}
