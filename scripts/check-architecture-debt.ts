import { execFileSync } from "node:child_process";
import { existsSync, readdirSync, readFileSync } from "node:fs";
import path from "node:path";

import {
	BASELINE_DIRECTORY,
	DEBT_MARKER,
	isDebt,
	storeEntry,
} from "./lib/architecture-baselines.ts";
import { debtBase } from "./lib/debt-ratchet.ts";
import { environmentWithoutGitRepository } from "./lib/git-environment.ts";
import { readObjects } from "./lib/git-objects.ts";
import { changedJava, javaRenames, MODULE_MAP } from "./lib/java-imports.ts";
import { CAPTURE_LIMIT_BYTES } from "./lib/process.ts";

export { BASELINE_DIRECTORY, DEBT_MARKER, isDebt } from "./lib/architecture-baselines.ts";

interface Entry {
	readonly reason: string;
	readonly line: number;
}

// A move changes the spelling of a caller or target. Both ends must still identify the same use.
function previousKey(key: string, moves: ReadonlyMap<string, string>) {
	const prefix = "de.tum.cit.aet.hephaestus.";
	return key
		.split(" -> ")
		.map((type) => {
			if (type.startsWith(prefix)) {
				const name = type.slice(prefix.length);
				return prefix + (moves.get(name) ?? name);
			}
			return moves.get(type) ?? type;
		})
		.join(" -> ");
}

function entries(name: string, source: string): Map<string, Entry> {
	const result = new Map<string, Entry>();
	for (const [index, raw] of source.split("\n").entries()) {
		const entry = storeEntry(raw);
		if (!entry) {
			continue;
		}
		const { key, reason } = entry;
		if (result.has(key)) {
			throw new Error(`${name}:${String(index + 1)}: duplicate entry for ${key}.`);
		}
		result.set(key, { reason, line: index + 1 });
	}
	return result;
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
	moves: ReadonlyMap<string, string> = new Map(),
): DebtCount[] {
	if (!hasDebtList(name, source, base)) {
		return [];
	}
	const previous = entries(name, base ?? "");
	const frozen =
		base !== undefined &&
		[
			"moved-mentoring-packages.txt",
			"foreign-uses.txt",
			"server-parts.txt",
			"review-cases.txt",
			"learning-workflows.txt",
			"mentoring-slack.txt",
			"server-tables.txt",
			"server-database.txt",
			"webapp-structure.txt",
		].includes(name);
	const current = entries(name, source);
	const problems: string[] = [];
	for (const [key, entry] of current) {
		if (
			[
				"server-parts.txt",
				"review-cases.txt",
				"learning-workflows.txt",
				"mentoring-slack.txt",
				"server-tables.txt",
				"server-database.txt",
			].includes(name) &&
			entry.reason === ""
		) {
			problems.push(`${name}:${String(entry.line)}: add the owner of ${key} after " | ".`);
			continue;
		}
		const oldKey = previousKey(key, moves);
		const prior = previous.get(oldKey);
		if (frozen && prior !== undefined && prior.reason !== "" && prior.reason !== entry.reason) {
			problems.push(`${name}:${String(entry.line)}: keep the owner and reason of ${key}.`);
			continue;
		}
		if (oldKey !== key && current.has(oldKey)) {
			problems.push(`${name}:${String(entry.line)}: remove the previous name of ${key}.`);
			continue;
		}
		if (prior !== undefined) {
			continue;
		}

		if (frozen) {
			problems.push(
				`${name}:${String(entry.line)}: this list can only shrink, so it cannot take ${key}. Use an interface that the owner publishes, or add one to the owner: docs/contributor/system-design.mdx.`,
			);
		} else if (entry.reason === "") {
			problems.push(
				`${name}:${String(entry.line)}: ${key}. Append " | " and a one-line reason for this exception.`,
			);
		}
	}
	return [{ baseline: name.replace(/\.txt$/u, ""), total: current.size, problems }];
}

/** These lists must shrink while the pull request that introduced them is still open. */
const SHRINKS_FROM_ITS_FIRST_VERSION = new Set([
	"server-parts.txt",
	"review-cases.txt",
	"learning-workflows.txt",
	"mentoring-slack.txt",
	"server-tables.txt",
	"server-database.txt",
	"webapp-structure.txt",
]);

// Read the first-parent history once for the map and all lists, oldest version first.
function versions(cwd: string, revision: string) {
	const history = git(
		[
			"log",
			"--first-parent",
			"--reverse",
			// A replacement list must freeze even if its first version resembles another list.
			"--no-renames",
			"--format=@%H",
			"--name-status",
			"--diff-filter=AM",
			`${revision}..HEAD`,
			"--",
			MODULE_MAP,
			BASELINE_DIRECTORY,
		],
		cwd,
	);
	const changes = new Map<string, string[]>();
	let commit = "";
	for (const line of history.split("\n")) {
		if (line.startsWith("@")) {
			commit = line.slice(1);
			continue;
		}
		const [status, file] = line.split("\t");
		if (file !== undefined && (file !== MODULE_MAP || status === "A")) {
			const commits = changes.get(file) ?? [];
			commits.push(commit);
			changes.set(file, commits);
		}
	}
	return changes;
}

function hasNewKey(version: ReadonlyMap<string, Entry>, kept: ReadonlyMap<string, Entry>) {
	return [...version.keys()].some((key) => !kept.has(key));
}

const object = (commit: string, name: string) => `${commit}:${BASELINE_DIRECTORY}/${name}`;

export function measure(cwd: string, revision: string | undefined): DebtCount[] {
	const listed =
		revision === undefined
			? new Set<string>()
			: new Set(
					git(["ls-tree", "--name-only", `${revision}:${BASELINE_DIRECTORY}`], cwd)
						.split("\n")
						.filter((name) => name !== ""),
				);
	const changes = revision === undefined ? new Map<string, string[]>() : versions(cwd, revision);
	const start =
		revision !== undefined &&
		existsSync(path.join(cwd, MODULE_MAP)) &&
		git(["ls-tree", "--name-only", revision, "--", MODULE_MAP], cwd).trim() === ""
			? (changes.get(MODULE_MAP)?.[0] ?? "HEAD")
			: revision;
	const baseOf = (name: string, base: string) =>
		name === "foreign-uses.txt" ? (start ?? base) : base;
	const versionsOf = (name: string) => changes.get(`${BASELINE_DIRECTORY}/${name}`) ?? [];
	const lists = readObjects(cwd, [
		...(revision === undefined
			? []
			: [...listed].map((name) => object(baseOf(name, revision), name))),
		...[...SHRINKS_FROM_ITS_FIRST_VERSION]
			.filter((name) => !listed.has(name))
			.flatMap((name) => versionsOf(name).map((commit) => object(commit, name))),
	]);
	const sourceAt = (commit: string, name: string) => {
		const source = lists.get(object(commit, name));
		if (source === undefined) {
			throw new Error(`${name}: Git cannot read it at ${commit}.`);
		}
		return source;
	};
	const before = (name: string, base: string) => {
		if (listed.has(name)) {
			const commit = baseOf(name, base);
			return { commit, source: sourceAt(commit, name) };
		}
		if (!SHRINKS_FROM_ITS_FIRST_VERSION.has(name)) {
			return;
		}
		// A key that disappeared in any earlier version cannot come back.
		const [first, ...later] = versionsOf(name);
		if (first === undefined) {
			return;
		}
		const read = (commit: string) => entries(name, sourceAt(commit, name));
		let commit = first;
		let kept = read(first);
		for (const next of later) {
			const version = read(next);
			const moved =
				name === "server-parts.txt" && hasNewKey(version, kept)
					? javaRenames(cwd, commit, next)
					: new Map<string, string>();
			for (const key of version.keys()) {
				const prior = previousKey(key, moved);
				if (!kept.has(prior) || (prior !== key && version.has(prior))) {
					version.delete(key);
				}
			}
			kept = version;
			commit = next;
		}
		const source = [
			DEBT_MARKER,
			...[...kept].map(([key, entry]) => `${key} | ${entry.reason}`),
		].join("\n");
		return { commit, source };
	};
	const directory = path.join(cwd, BASELINE_DIRECTORY);
	const current = revision !== undefined && !existsSync(directory) ? [] : readdirSync(directory);
	const now = (name: string) => {
		const file = path.join(cwd, BASELINE_DIRECTORY, name);
		return existsSync(file) ? readFileSync(file, "utf8") : "";
	};
	if (start !== undefined) {
		const problems = changedJava(
			cwd,
			start,
			new Set(entries("server-parts.txt", now("server-parts.txt")).keys()),
		);
		if (problems.length > 0) {
			throw new Error(problems.join("\n"));
		}
	}
	return current
		.filter((name) => name.endsWith(".txt"))
		.toSorted()
		.flatMap((name) => {
			const source = now(name);
			const previous = revision === undefined ? undefined : before(name, revision);
			const base = revision === undefined ? source : previous?.source;
			const moves =
				previous !== undefined &&
				(name === "server-parts.txt" || name === "foreign-uses.txt") &&
				hasNewKey(entries(name, source), entries(name, previous.source))
					? javaRenames(cwd, previous.commit)
					: undefined;
			const counts = baselineCount(name, source, base, moves);
			const count = counts[0];
			if (
				base !== undefined &&
				isDebt(base) &&
				count !== undefined &&
				(count.problems.length === 0 || name === "foreign-uses.txt")
			) {
				const allowed = baselineCount(name, base, base)[0]?.total ?? 0;
				if (count.total > allowed) {
					throw new Error(`${name} grew from ${String(allowed)} to ${String(count.total)}`);
				}
			}
			return counts;
		});
}

/** Integration folders that are part of the core. Every other folder under `integration/` is an adapter. */
const KERNEL = new Set(["core", "identity"]);

const PROVIDER = "(?:GITHUB|GITLAB|SLACK|OUTLINE|FIGMA)";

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

const TABLE =
	/@(?:Table|JoinTable|CollectionTable)\(\s*name\s*=\s*"(?:\\")?(?<table>\w+)(?:\\")?"/gu;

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
	const root = path.join(cwd, "server/application/src/main/java/de/tum/cit/aet/hephaestus");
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
