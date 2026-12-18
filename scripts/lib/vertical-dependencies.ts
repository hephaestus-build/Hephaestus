import { allowedDependencies, ownership } from "./server-ownership.ts";

export interface JavaSource {
	readonly relative: string;
	readonly source: string;
}

const prefix = "de.tum.cit.aet.hephaestus.";
const patterns = Object.entries(ownership)
	.flatMap(([owner, rules]) =>
		rules.map((rule) => ({
			owner,
			rank: rule.split("*")[0]?.length ?? 0,
			pattern: new RegExp(
				rule.includes("*") ? `^${rule.replaceAll("*", "[^/]*")}$` : `^${rule}(?:/|$)`,
				"u",
			),
		})),
	)
	.toSorted((a, b) => b.rank - a.rank);

export function ownerOf(file: string): string {
	const match = patterns.findIndex(({ pattern }) => pattern.test(file));
	const first = patterns[match];
	if (!first) {
		throw new Error(`Assign an owner to ${file}`);
	}
	for (let i = match + 1; patterns[i]?.rank === first.rank; i += 1) {
		const other = patterns[i];
		if (other?.pattern.test(file) === true && other.owner !== first.owner) {
			throw new Error(`Overlapping owners for ${file}`);
		}
	}
	return first.owner;
}

type Graph = Readonly<Record<string, readonly string[]>>;

export function verifyDirections(graph: Graph): void {
	const seen = new Set<string>();
	const visiting = new Set<string>();
	function visit(from: string): void {
		if (visiting.has(from)) {
			throw new Error(`Vertical dependency cycle through ${from}`);
		}
		if (seen.has(from)) {
			return;
		}
		const next = graph[from];
		if (!next) {
			throw new Error(`Unknown vertical ${from}`);
		}
		visiting.add(from);
		for (const to of next) {
			visit(to);
		}
		visiting.delete(from);
		seen.add(from);
	}
	for (const name of Object.keys(graph)) {
		visit(name);
	}
}

function parent(name: string): string {
	const i = name.lastIndexOf(".");
	return i === -1 ? "" : name.slice(0, i);
}

function enclosing<T>(index: ReadonlyMap<string, T>, name: string): T | undefined {
	for (let key = name; key !== ""; key = parent(key)) {
		const found = index.get(key);
		if (found !== undefined) {
			return found;
		}
	}
	return undefined;
}

const references =
	/\b(?<statement>import\s+(?:static\s+)?)?(?<root>[\w$]+)(?<selection>(?:\.[\w$]+)+)/gu;
// In Outer.@Nullable Inner the annotation belongs to the use, not the selected name.
const memberAnnotations = /\.(?:@[\w$.]+(?:\s*\([^()]*\)\s*|\s+))+/gu;
// Keep the five previously missed links identifiable even if callers change their nullness annotations.
const reviewState = "integration.scm.domain.pullrequest.RequestedReviewer.ReviewState";
const privateScmReviewMembers = [
	`activity.overview.WorkItemQueryRepository -> ${reviewState}`,
	`integration.scm.github.common.BaseGitHubProcessor -> ${reviewState}`,
	`integration.scm.gitlab.pullrequest.GitLabMergeRequestProcessor -> ${reviewState}`,
	`integration.scm.gitlab.pullrequest.GitLabMergeRequestReadiness -> ${reviewState}`,
	"integration.scm.gitlab.pullrequestreviewthread.GitLabPullRequestReviewThreadProcessor -> integration.scm.domain.pullrequestreviewcomment.PullRequestReviewComment.Side",
];
const table = /@(?:Table|JoinTable|CollectionTable)\s*\(\s*name\s*=\s*"(?:\\")?(?<table>\w+)/gu;
const tokens = /\/\*[\s\S]*?\*\/|\/\/[^\n]*|"""[\s\S]*?"""|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'/gu;
const write =
	/\b(?:insert\s+into|delete\s+from|merge\s+into|update(?=\s+[^;]{1,120}?\s+set\b))\s+(?:public\.)?(?:\\?")?(?<table>\w+)/giu;
const springRepository = /\binterface\s+\w+\s+extends\s+[\w.]*Repository\s*</u;
const receiver = /\b(?<type>(?:\w+\.)*[A-Z]\w*)\s+(?<variable>\w+)\b/gu;
const call = /\b(?<variable>\w+)\s*\.\s*(?<method>\w+)\s*\(/gu;
// Inherited CRUD methods have no declaration in the application's source.
const springWrites = [
	"save",
	"saveAll",
	"saveAndFlush",
	"saveAllAndFlush",
	"flush",
	"delete",
	"deleteById",
	"deleteAll",
	"deleteAllById",
	"deleteInBatch",
	"deleteAllInBatch",
	"deleteAllByIdInBatch",
];
const modifying =
	/@(?:org\.springframework\.data\.jpa\.repository\.)?Modifying\b[^;]*?\b(?:int|Integer|void|Void)\s+(?<method>\w+)\s*\(/gu;
const derivedDelete = /\s(?<method>(?:delete|remove)(?:[A-Z]\w*)?By[A-Z_]\w*)\s*\(/gu;

interface Repository {
	readonly owner: string;
	readonly writes: ReadonlySet<string>;
}

function repositoryWrites(code: string): Set<string> {
	const methods = new Set(springWrites);
	for (const pattern of [modifying, derivedDelete]) {
		for (const [, method] of code.matchAll(pattern)) {
			if (method !== undefined) {
				methods.add(method);
			}
		}
	}
	return methods;
}

const named = /@(?:org\.springframework\.modulith\.)?NamedInterface\b/u;
const declarations =
	/@(?:org\.springframework\.modulith\.)?NamedInterface\b|\b(?:class|record|enum|interface)\s+(?<type>[\w$]+)|[(){};]/gu;

// Keep the package separate from the type name. A named member type exposes
// neither its enclosing type nor a sibling. Local classes cannot be imported.
function indexTypes(
	code: string,
	pkg: string,
	packages: Map<string, string>,
	exposed: Set<string>,
): void {
	const scope: (string | undefined)[] = [pkg];
	let depth = 0;
	let published = false;
	let pending: string | undefined;
	for (const [token, declaration] of code.matchAll(declarations)) {
		if (token === "(") {
			depth += 1;
		} else if (token === ")") {
			depth -= 1;
		} else if (depth === 0) {
			const container = scope.at(-1);
			if (token.startsWith("@")) {
				published = true;
			} else if (declaration !== undefined && container !== undefined) {
				pending = `${container}.${declaration}`;
				packages.set(pending, pkg);
				if (published) {
					exposed.add(pending);
				}
			} else {
				if (token === "{") {
					scope.push(pending);
				} else if (token === "}") {
					scope.pop();
				}
				pending = undefined;
				published = false;
			}
		}
	}
}

// Keep source-only links, including constants that javac inlines. ArchUnit and the
// table ownership suite separately check compiled references and assembled queries.
export function verticalCounts(files: readonly JavaSource[]): Map<string, number> {
	verifyDirections(allowedDependencies);
	const owners = new Map<string, string>();
	const packages = new Map<string, string>();
	const modules = new Map<string, string>();
	const exposed = new Set<string>();
	const repositories = new Map<string, Repository>();
	const tables = new Map<string, string>();
	const counts = new Map<string, number>();
	const hit = (key: string) => counts.set(key, (counts.get(key) ?? 0) + 1);
	const sources = files.map(({ relative, source }) => {
		const file = relative.replaceAll("\\", "/");
		const name = prefix + file.replace(/\.java$/u, "").replaceAll("/", ".");
		const owner = ownerOf(file);
		owners.set(name, owner);
		const pkg = parent(name);
		for (const [, value] of source.matchAll(table)) {
			if (value !== undefined) {
				tables.set(value.toLowerCase(), owner);
			}
		}
		const literals: string[] = [];
		const code = source.replaceAll(tokens, (token: string) => {
			if (token.startsWith('"')) {
				literals.push(token);
			}
			return " ";
		});
		if (file.endsWith("package-info.java")) {
			if (/@(?:org\.springframework\.modulith\.)?ApplicationModule\b/u.test(code)) {
				modules.set(pkg, pkg);
			}
			if (named.test(code)) {
				exposed.add(pkg);
			}
		} else {
			packages.set(name, pkg);
			indexTypes(code, pkg, packages, exposed);
			if (springRepository.test(code) || /@(?:[\w.]+\.)?Modifying\b/u.test(code)) {
				repositories.set(name, { owner, writes: repositoryWrites(code) });
			}
		}
		return { source: code, name, owner, pkg, literals };
	});
	const index = { modules, exposed, counts, owners, packages, hit };
	for (const file of sources) {
		const aliases = countReferences(file, index);
		const { source, owner, pkg, literals } = file;
		const variables = new Map<string, Repository>();
		for (const [, name, variable] of source.matchAll(receiver)) {
			if (name === undefined || variable === undefined) {
				continue;
			}
			const type = name.startsWith(prefix) ? name : (aliases.get(name) ?? `${pkg}.${name}`);
			const repository = repositories.get(type);
			if (repository !== undefined && repository.owner !== owner) {
				variables.set(variable, repository);
			}
		}
		if (variables.size > 0) {
			for (const [, variable, method] of source.matchAll(call)) {
				const repository = variables.get(variable ?? "");
				if (repository !== undefined && method !== undefined && repository.writes.has(method)) {
					hit(`repository ${owner} -> ${repository.owner} ${method}`);
				}
			}
		}
		for (const literal of literals) {
			for (const [, name] of literal.matchAll(write)) {
				if (name === undefined) {
					continue;
				}
				const other = tables.get(name.toLowerCase());
				if (other !== undefined && other !== owner) {
					hit(`sql ${owner} -> ${other} ${name}`);
				}
			}
		}
	}
	counts.set(
		"private-scm-review-members",
		privateScmReviewMembers.filter((link) => counts.has(`private-link ${link}`)).length,
	);
	return counts;
}

interface SourceIndex {
	readonly packages: ReadonlyMap<string, string>;
	readonly modules: ReadonlyMap<string, string>;
	readonly owners: ReadonlyMap<string, string>;
	readonly exposed: ReadonlySet<string>;
	readonly counts: Map<string, number>;
	readonly hit: (key: string) => void;
}

function declaringType(target: string, owners: ReadonlyMap<string, string>): string {
	let type = target;
	while (type && !owners.has(type)) {
		type = parent(type);
	}
	return type;
}

function resolveReference(
	root: string | undefined,
	selection: string | undefined,
	aliases: ReadonlyMap<string, string>,
): string | undefined {
	if (root === undefined || selection === undefined) {
		return undefined;
	}
	const qualifier = root === "de" ? root : aliases.get(root);
	return qualifier === undefined ? undefined : qualifier + selection;
}

function countModuleLink(
	index: SourceIndex,
	caller: string,
	from: string | undefined,
	type: string,
	targetPackage: string,
	isImport: boolean,
): void {
	const { modules, exposed, counts, hit } = index;
	const to = enclosing(modules, targetPackage);
	if (from !== undefined && to !== undefined && from !== to) {
		const edge = `${from.slice(prefix.length)} -> ${to.slice(prefix.length)}`;
		counts.set(`module ${edge}`, 1);
		if (to !== targetPackage && !exposed.has(targetPackage) && !exposed.has(type)) {
			if (isImport) {
				hit(`internal-import ${edge}`);
			}
			counts.set(`private-link ${caller.slice(prefix.length)} -> ${type.slice(prefix.length)}`, 1);
		}
	}
}

function countReferences(
	file: { source: string; name: string; owner: string; pkg: string },
	index: SourceIndex,
): Map<string, string> {
	const { modules, owners, packages, hit } = index;
	const { source, owner, pkg } = file;
	const from = enclosing(modules, pkg);
	const aliases = new Map<string, string>();
	const destinations = new Set<string>();
	// Java accepts whitespace or a comment on either side of a dot.
	const selections = source.replaceAll(/\s*\.\s*/gu, ".").replaceAll(memberAnnotations, ".");
	for (const [, statement, root, selection] of selections.matchAll(references)) {
		const target = resolveReference(root, selection, aliases);
		if (target === undefined) {
			continue;
		}
		const type = declaringType(target, packages);
		const targetPackage = packages.get(type);
		if (targetPackage === undefined) {
			continue;
		}
		const fileType = declaringType(type, owners);
		const other = owners.get(fileType);
		if (other === undefined) {
			continue;
		}
		if (statement !== undefined && type === target) {
			const simple = type.slice(type.lastIndexOf(".") + 1);
			aliases.set(simple, type);
		}
		countModuleLink(index, file.name, from, type, targetPackage, statement !== undefined);
		if (
			owner !== other &&
			Object.hasOwn(allowedDependencies, owner) &&
			Object.hasOwn(allowedDependencies, other)
		) {
			destinations.add(fileType);
		}
	}
	for (const type of destinations) {
		const other = owners.get(type);
		if (other !== undefined) {
			const kind = allowedDependencies[owner]?.includes(other) === true ? "allowed" : "debt";
			hit(`${kind} ${owner} -> ${other}`);
		}
	}
	return aliases;
}
export function growth(
	previous: ReadonlyMap<string, number>,
	current: ReadonlyMap<string, number>,
): string[] {
	const problems: string[] = [];
	for (const [key, count] of current) {
		const before = previous.get(key) ?? 0;
		if (count > before) {
			problems.push(`${key} grew from ${String(before)} to ${String(count)}`);
		}
	}
	return problems;
}
