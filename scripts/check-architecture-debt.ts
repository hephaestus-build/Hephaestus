import { execFileSync } from "node:child_process";
import { existsSync, readdirSync, readFileSync } from "node:fs";
import path from "node:path";

import { debtBase } from "./lib/debt-ratchet.ts";
import { environmentWithoutGitRepository } from "./lib/git-environment.ts";
import { CAPTURE_LIMIT_BYTES } from "./lib/process.ts";
import { snapshot as sourceSnapshot } from "./vertical-trees.ts";
import { canExpose, movedUses } from "./verticals/moved-uses.ts";
import { repositoryPath } from "./verticals/paths.ts";
import {
	main,
	packageName,
	placed,
	renamed,
	type Sources,
	withNestedNames,
} from "./verticals/plan.ts";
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

interface Entry {
	readonly count: number;
	/** Whether the line writes its count. */
	readonly counted: boolean;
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
		const { key, count, counted } = entry;
		const reason = entry.reason || heading;
		if (result.has(key)) {
			throw new Error(`${name}:${String(index + 1)}: duplicate entry for ${key}.`);
		}
		result.set(key, { count, counted, reason, line: index + 1 });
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

function hasDebtList(name: string, source: string, base?: string) {
	// Java ends a line at a lone carriage return too, so a comment could hide an entry from this gate.
	if (/\r(?!\n)/u.test(source)) {
		throw new Error(`${name}: remove the carriage return that does not end a line.`);
	}
	if (!isDebt(source)) {
		if (base !== undefined && isDebt(base)) {
			throw new Error(`${name}: restore the first line "${DEBT_MARKER}".`);
		}
		return false;
	}
	return true;
}

export function baselineCount(
	name: string,
	source: string,
	base?: string,
	projected?: string,
	exposed?: ReturnType<typeof movedUses>,
): DebtCount[] {
	if (!hasDebtList(name, source, base)) {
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
		// A new count on a listed use is a new use. Only a use that the base has without a line can enter with a move.
		const arrives = old === undefined && exposed?.(name, key, entry.count, entry.counted) === true;
		if (arrives) {
			if (entry.reason === "") {
				problems.push(
					`${name}:${String(entry.line)}: give the reason for ${key}, which this move exposes.`,
				);
			}
		} else if (frozen) {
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
// disappeared and a new source at its mapped destination, with its new name, establish a rename.
function movedSources(cwd: string, revision: string) {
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
		const target = main + renamed(placed("java", relative));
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
	const files: Sources = moved.size === 0 ? new Map() : sourceSnapshot(revision, cwd);
	for (const [file, target] of moved) {
		if (!files.has(target)) {
			continue;
		}
		// Two packages can become one. The description that was there stays.
		if (!target.endsWith("/package-info.java")) {
			throw new Error(`Existing source cannot receive a rename: ${target}`);
		}
		moved.delete(file);
	}
	return { files, moved };
}

function withPresentNames(cwd: string, list: string) {
	return withNestedNames(list, (file) => {
		const now = path.join(cwd, main, file);
		return existsSync(now) ? readFileSync(now, "utf8") : undefined;
	});
}

function project(cwd: string, { files, moved }: ReturnType<typeof movedSources>) {
	const lists = projectStores(files, moved, (file) => readFileSync(path.join(cwd, file), "utf8"));
	return new Map([...lists].map(([file, list]) => [file, withPresentNames(cwd, list)]));
}

export function projectedBaselines(cwd: string, revision: string) {
	return project(cwd, movedSources(cwd, revision));
}

export function measure(cwd: string, revision: string | undefined): DebtCount[] {
	const change = revision === undefined ? undefined : movedSources(cwd, revision);
	const moves = change !== undefined && change.moved.size > 0;
	const projected = change === undefined ? undefined : project(cwd, change);
	const listed =
		revision === undefined
			? new Set<string>()
			: new Set(
					git(["ls-tree", "--name-only", `${revision}:${BASELINE_DIRECTORY}`], cwd)
						.split("\n")
						.filter((name) => name !== ""),
				);
	// A change can give a nested type its new name without moving a file, so the base list needs the names too.
	const before = (name: string) =>
		revision !== undefined && listed.has(name)
			? withPresentNames(cwd, git(["show", `${revision}:${BASELINE_DIRECTORY}/${name}`], cwd))
			: undefined;
	const listedBefore = (name: string) =>
		projected?.get(`${BASELINE_DIRECTORY}/${name}`) ?? before(name);
	const directory = path.join(cwd, BASELINE_DIRECTORY);
	const current = revision !== undefined && !existsSync(directory) ? [] : readdirSync(directory);
	for (const name of listed.difference(new Set(current))) {
		if (!name.endsWith(".txt")) {
			continue;
		}
		const base = listedBefore(name);
		if (base !== undefined && isDebt(base) && entries(name, base).size > 0) {
			throw new Error(`${name}: restore the file, or empty the list in an earlier change.`);
		}
	}
	const known = moves
		? movedUses(
				change.files,
				change.moved,
				listedBefore,
				() =>
					javaFiles(path.join(cwd, main)).map(
						(file) => main + repositoryPath(path.relative(path.join(cwd, main), file)),
					),
				(file) => {
					const now = path.join(cwd, file);
					return existsSync(now) ? readFileSync(now, "utf8") : undefined;
				},
			)
		: undefined;
	const now = (name: string) => {
		const file = path.join(cwd, BASELINE_DIRECTORY, name);
		return existsSync(file) ? readFileSync(file, "utf8") : "";
	};
	// Only a module that leaves the open list can join the list of closed modules in a cycle.
	const afterClosing = (name: string, list: string | undefined) => {
		if (name !== "moved-cycle-modules.txt" || list === undefined || revision === undefined) {
			return list;
		}
		const previous = projected?.get(`${BASELINE_DIRECTORY}/${OPEN}`) ?? before(OPEN) ?? "";
		const open = entries(OPEN, now(OPEN));
		const cycles = entries(name, list);
		const closed = [...entries(OPEN, previous).keys()].filter(
			(module) => !open.has(module) && !cycles.has(module),
		);
		return [list, ...closed].join("\n");
	};
	return current
		.filter((name) => name.endsWith(".txt"))
		.toSorted()
		.flatMap((name) => {
			const source = now(name);
			const base = afterClosing(name, revision === undefined ? source : before(name));
			const exposed = canExpose(name) ? known : undefined;
			const projection = afterClosing(name, projected?.get(`${BASELINE_DIRECTORY}/${name}`));
			const moved = projection ?? (exposed ? base : undefined);
			const counts = baselineCount(name, source, base, moved, exposed);
			const count = counts[0];
			if (
				base !== undefined &&
				isDebt(base) &&
				count !== undefined &&
				count.problems.length === 0
			) {
				const allowed = baselineCount(name, base, base)[0]?.total ?? 0;
				// A package move exposes keys that were inside one module. Each still needs a reason.
				const grows = exposed !== undefined || (name === "split-foreign-keys.txt" && moves);
				if (count.total > allowed && !grows && !acceptsNewReasons(name, allowed)) {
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
