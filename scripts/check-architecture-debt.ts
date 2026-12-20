import { execFileSync } from "node:child_process";
import { existsSync, readdirSync, readFileSync } from "node:fs";
import path from "node:path";

import { debtBase } from "./lib/debt-ratchet.ts";
import { environmentWithoutGitRepository } from "./lib/git-environment.ts";
import { CAPTURE_LIMIT_BYTES } from "./lib/process.ts";
import { snapshot as sourceSnapshot } from "./vertical-trees.ts";
import { root as basePackage } from "./verticals/paths.ts";
import { destination, main, mappedOwner, packageName } from "./verticals/plan.ts";
import {
	acceptsNewReasons,
	BASELINE_DIRECTORY,
	DEBT_MARKER,
	isDebt,
	isFrozen,
	projectStores,
	storeEntry,
	TABLE,
} from "./verticals/store.ts";

export { BASELINE_DIRECTORY, DEBT_MARKER, isDebt } from "./verticals/store.ts";

const OPEN = "open-modules.txt";
const INTERNAL_USES = "moved-internal-uses.txt";

interface Entry {
	readonly count: number;
	readonly reason: string;
	readonly line: number;
}

function entries(name: string, source: string): Map<string, Entry> {
	const result = new Map<string, Entry>();
	// The entries of a frozen list can share one reason: the comment directly above their block.
	let heading = "";
	for (const [index, raw] of source.split("\n").entries()) {
		const entry = storeEntry(raw);
		if (!entry) {
			const comment = raw.trim();
			heading = isFrozen(name) && comment !== DEBT_MARKER ? comment.replace(/^#\s*/u, "") : "";
			continue;
		}
		const { key, count } = entry;
		const reason = entry.reason || heading;
		if (result.has(key)) {
			throw new Error(`${name}:${String(index + 1)}: duplicate entry for ${key}.`);
		}
		result.set(key, { count, reason, line: index + 1 });
	}
	return result;
}

function size(list: ReadonlyMap<string, Entry>): number {
	return [...list.values()].reduce((sum, entry) => sum + entry.count, 0);
}

function wording(text: string): string {
	return text
		.toLowerCase()
		.replaceAll(/[^\p{L}\p{N}]+/gu, " ")
		.trim();
}

function isCopied(key: string, reason: string, lists: readonly ReadonlyMap<string, Entry>[]) {
	return lists.some((list) =>
		[...list].some(([other, entry]) => other !== key && wording(entry.reason) === wording(reason)),
	);
}

export interface DebtCount {
	readonly baseline: string;
	readonly total: number;
	readonly problems: readonly string[];
}

function git(args: readonly string[], cwd: string): string {
	return execFileSync("git", args, {
		cwd,
		encoding: "utf8",
		env: environmentWithoutGitRepository(),
		maxBuffer: CAPTURE_LIMIT_BYTES,
	});
}

export function baselineCount(
	name: string,
	source: string,
	base?: string,
	projected?: string,
): DebtCount[] {
	// Java ends a line at a lone carriage return too, so a comment could hide an entry from this gate.
	if (/\r(?!\n)/u.test(source)) {
		throw new Error(`${name}: remove the carriage return that does not end a line.`);
	}
	if (!isDebt(source)) {
		if (base !== undefined && isDebt(base)) {
			throw new Error(`${name}: restore the first line "${DEBT_MARKER}".`);
		}
		return [];
	}
	const previous = entries(name, projected ?? base ?? "");
	const frozen = base !== undefined && isFrozen(name);
	const ownReason = base !== undefined && acceptsNewReasons(name, size(previous));
	const current = entries(name, source);
	const problems: string[] = [];
	let total = 0;
	for (const [key, entry] of current) {
		total += entry.count;
		const old = previous.get(key);
		if (old !== undefined && entry.count <= old.count) {
			continue;
		}
		if (frozen) {
			problems.push(
				`${name}:${String(entry.line)}: this list can only shrink, so it cannot take ${key}. Use an interface that the owner publishes, or add one to the owner: scripts/verticals/README.md#when-a-list-refuses-an-entry.`,
			);
		} else if (projected !== undefined) {
			problems.push(`${name}:${String(entry.line)}: a package move cannot add or increase ${key}.`);
		} else if (entry.reason === "") {
			problems.push(
				`${name}:${String(entry.line)}: ${key} (${String(old?.count ?? 0)} -> ${String(entry.count)}). Append " | " and a one-line reason for this exception.`,
			);
		} else if (ownReason && isCopied(key, entry.reason, [previous, current])) {
			problems.push(
				`${name}:${String(entry.line)}: ${key} repeats the reason of another entry. Say why this key needs its exception.`,
			);
		}
	}
	return [{ baseline: name.replace(/\.txt$/u, ""), total, problems }];
}

// Compare both sides in the checkout's namespace. Only an old source that
// disappeared and a new source at its mapped destination establish a rename.
export function projectedBaselines(cwd: string, revision: string) {
	const deleted = git(
		["diff", "--no-renames", "--diff-filter=D", "--name-only", "-z", revision, "--", main],
		cwd,
	);
	const moved = new Map<string, string>();
	for (const file of deleted.split("\0")) {
		if (!file.endsWith(".java")) {
			continue;
		}
		const relative = file.slice(main.length);
		const assigned = mappedOwner("java", relative);
		if (assigned === null || !assigned.startsWith("owner:")) {
			continue;
		}
		const target = main + destination(assigned.slice("owner:".length), relative);
		const current = path.join(cwd, target);
		if (
			!existsSync(path.join(cwd, file)) &&
			existsSync(current) &&
			readFileSync(current, "utf8")
				.split(/\r?\n/u)
				.includes(`package ${packageName(target)};`)
		) {
			moved.set(file, target);
		}
	}
	if (moved.size === 0) {
		return new Map<string, string>();
	}
	const files = sourceSnapshot(revision, cwd);
	for (const target of moved.values()) {
		if (files.has(target)) {
			throw new Error(`Existing source cannot receive a rename: ${target}`);
		}
	}
	return projectStores(files, moved, (file) => readFileSync(path.join(cwd, file), "utf8"));
}

/**
 * The entries that may change lists because this change closes their module, which enforces its interfaces from then on.
 * The module's name can move from `open-modules.txt` to `moved-cycle-modules.txt`, and a listed use of its types from
 * `moved-internal-uses.txt` to `hidden-types.txt`. Each entry leaves the one list as it enters the other, so the two
 * lists together never grow.
 */
function exchangeable(
	name: string,
	before: (name: string) => string,
	now: (name: string) => string,
): string[] {
	const source = { "moved-cycle-modules.txt": OPEN, "hidden-types.txt": INTERNAL_USES }[name];
	if (source === undefined) {
		return [];
	}
	const gone = (list: string) => {
		const left = entries(list, now(list));
		return [...entries(list, before(list))].filter(([key]) => !left.has(key));
	};
	const closed = gone(OPEN).map(([module]) => module);
	if (source === OPEN) {
		return closed;
	}
	return gone(source)
		.filter(([use]) => closed.some((module) => use.includes(` -> ${basePackage}.${module}.`)))
		.map(([use, { count }]) => `${use} x${String(count)}`);
}

function extended(name: string, base: string, additions: readonly string[]): string {
	const listed = entries(name, base);
	return [base, ...additions.filter((line) => !listed.has(storeEntry(line)?.key ?? ""))].join("\n");
}

export function measure(cwd: string, revision: string | undefined): DebtCount[] {
	const projected = revision === undefined ? undefined : projectedBaselines(cwd, revision);
	const listed =
		revision === undefined
			? new Set<string>()
			: new Set(
					git(["ls-tree", "--name-only", `${revision}:${BASELINE_DIRECTORY}`], cwd)
						.split("\n")
						.filter((name) => name !== ""),
				);
	const before = (name: string) =>
		revision !== undefined && listed.has(name)
			? git(["show", `${revision}:${BASELINE_DIRECTORY}/${name}`], cwd)
			: undefined;
	const now = (name: string) => {
		const file = path.join(cwd, BASELINE_DIRECTORY, name);
		return existsSync(file) ? readFileSync(file, "utf8") : "";
	};
	const earlier = (name: string) =>
		projected?.get(`${BASELINE_DIRECTORY}/${name}`) ?? before(name) ?? "";
	const afterClosing = (name: string, list: string | undefined) =>
		list === undefined || revision === undefined
			? list
			: extended(name, list, exchangeable(name, earlier, now));
	return readdirSync(path.join(cwd, BASELINE_DIRECTORY))
		.filter((name) => name.endsWith(".txt"))
		.toSorted()
		.flatMap((name) => {
			const source = now(name);
			const base = afterClosing(name, revision === undefined ? source : before(name));
			const moved = afterClosing(name, projected?.get(`${BASELINE_DIRECTORY}/${name}`));
			const counts = baselineCount(name, source, base, moved);
			const count = counts[0];
			if (
				base !== undefined &&
				isDebt(base) &&
				count !== undefined &&
				count.problems.length === 0
			) {
				const allowed = baselineCount(name, base, base)[0]?.total ?? 0;
				// A package move exposes keys that were inside one module. Each still needs a reason.
				const exposed = name === "split-foreign-keys.txt" && (projected?.size ?? 0) > 0;
				if (count.total > allowed && !exposed && !acceptsNewReasons(name, allowed)) {
					throw new Error(`${name} grew from ${String(allowed)} to ${String(count.total)}`);
				}
			}
			return counts;
		});
}

/** Integration folders that are part of the core. Every other folder under `integration/` is an adapter. */
const KERNEL = new Set(["core", "identity"]);

const PROVIDER = "(?:GITHUB|GITLAB|SLACK|OUTLINE|FIGMA|APOLLON)";

/**
 * A core branch that selects by provider or item kind: a `case`, an `==` or an `equals` on a provider constant, a
 * `scm.*` kind or a `kind`. Each one is code that a new integration must touch, so the count falls as the core leans.
 */
const BRANCH = new RegExp(
	[
		`\\bcase\\s+(?:\\w+\\.)*${PROVIDER}\\b`,
		`[=!]=\\s*(?:\\w+\\.)*${PROVIDER}\\b`,
		`\\b${PROVIDER}\\s*[=!]=`,
		`\\.equals\\(\\s*(?:\\w+\\.)*${PROVIDER}\\s*\\)`,
		`\\bcase\\s+"scm\\.`,
		`"scm\\.[\\w.]+"\\s*\\.equals\\(`,
		`\\.equals\\(\\s*"scm\\.`,
		`\\bkind(?:\\(\\))?\\s*[=!]=`,
		`\\.kind\\(\\)\\.equals\\(`,
	].join("|"),
	"gu",
);

function withoutComments(source: string): string {
	return source.replaceAll(/\/\*[\s\S]*?\*\//gu, "").replaceAll(/\/\/[^\n]*/gu, "");
}

function javaFiles(directory: string): string[] {
	return readdirSync(directory, { withFileTypes: true }).flatMap((entry) => {
		const file = path.join(directory, entry.name);
		if (entry.isDirectory()) {
			return javaFiles(file);
		}
		return entry.name.endsWith(".java") ? [file] : [];
	});
}

function isAdapter(relative: string): boolean {
	const [top, folder] = relative.split(/[\\/]/u);
	return (
		top === "integration" &&
		folder !== undefined &&
		!folder.endsWith(".java") &&
		!KERNEL.has(folder)
	);
}

export interface Leanness {
	readonly tables: number;
	readonly coreProviderBranches: number;
}

/** Both source counts are estimates. Neither affects the gate. */
export function leanness(
	files: readonly { readonly relative: string; readonly source: string }[],
): Leanness {
	const tables = new Set<string>();
	let coreProviderBranches = 0;
	for (const { relative, source } of files) {
		const code = withoutComments(source);
		for (const match of code.matchAll(TABLE)) {
			tables.add(match.groups?.table ?? "");
		}
		if (!isAdapter(relative)) {
			coreProviderBranches += [...code.matchAll(BRANCH)].length;
		}
	}
	return { tables: tables.size, coreProviderBranches };
}

function metrics(lean: Leanness): Record<string, number> {
	return { tables: lean.tables, "core-provider-branches": lean.coreProviderBranches };
}

function sources(cwd: string): { relative: string; source: string }[] {
	const root = path.join(cwd, main);
	if (!existsSync(root)) {
		throw new Error(`Missing Java source root ${root}`);
	}
	return javaFiles(root).map((file) => ({
		relative: path.relative(root, file),
		source: readFileSync(file, "utf8"),
	}));
}

if (import.meta.main) {
	const cwd = process.cwd();
	const snapshot = process.argv.includes("--snapshot");
	const revision = snapshot ? undefined : debtBase(BASELINE_DIRECTORY, cwd);
	const counts = measure(cwd, revision);
	const found = counts.flatMap((count) => count.problems);
	if (snapshot || process.argv.includes("--json")) {
		console.log(
			JSON.stringify({
				...Object.fromEntries(counts.map((count) => [count.baseline, count.total])),
				...metrics(leanness(sources(cwd))),
			}),
		);
	} else {
		for (const count of counts) {
			console.log(`${count.baseline}: ${String(count.total)}`);
		}
	}
	if (found.length > 0) {
		console.error(found.join("\n"));
		process.exit(1);
	}
}
