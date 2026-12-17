import { execFileSync } from "node:child_process";
import { existsSync, readdirSync, readFileSync } from "node:fs";
import path from "node:path";

import { debtBase } from "./lib/debt-ratchet.ts";
import { environmentWithoutGitRepository } from "./lib/git-environment.ts";
import { CAPTURE_LIMIT_BYTES } from "./lib/process.ts";
import { growth, verticalCounts, type JavaSource } from "./lib/vertical-dependencies.ts";

/** Java checks each list against the code. This gate checks the reasons for changes against the base. */
export const BASELINE_DIRECTORY = "server/application/src/test/resources/architecture";

/** Unexplained entries may only shrink. Other lists in this directory have their own approval rules. */
export const DEBT_MARKER = "# debt: shrink-only";

interface Entry {
	readonly count: number;
	readonly reason: string;
	readonly line: number;
}

/** Keep the delimiter in sync with LegacyBoundaryBaseline. A field name can contain a literal #. */
function entries(name: string, source: string): Map<string, Entry> {
	const result = new Map<string, Entry>();
	for (const [index, raw] of source.split("\n").entries()) {
		const line = raw.trim();
		if (line === "" || line.startsWith("#")) {
			continue;
		}
		const separator = line.indexOf(" |");
		const entry = separator === -1 ? line : line.slice(0, separator).trimEnd();
		const reason = separator === -1 ? "" : line.slice(separator + 2).trim();
		const suffix = / x(?<count>\d+)$/u.exec(entry);
		const key = suffix === null ? entry : entry.slice(0, suffix.index);
		if (result.has(key)) {
			throw new Error(`${name}:${String(index + 1)}: duplicate entry for ${key}.`);
		}
		result.set(key, { count: Number(suffix?.groups?.count ?? 1), reason, line: index + 1 });
	}
	return result;
}

export function isDebt(source: string): boolean {
	return source.split("\n", 1)[0]?.trim() === DEBT_MARKER;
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

export function baselineCount(name: string, source: string, base?: string): DebtCount[] {
	if (!isDebt(source)) {
		if (base !== undefined && isDebt(base)) {
			throw new Error(`${name}: restore the first line "${DEBT_MARKER}".`);
		}
		return [];
	}
	const previous = entries(name, base ?? "");
	const problems: string[] = [];
	let total = 0;
	for (const [key, entry] of entries(name, source)) {
		total += entry.count;
		const old = previous.get(key);
		if ((old === undefined || entry.count > old.count) && entry.reason === "") {
			problems.push(
				`${name}:${String(entry.line)}: ${key} (${String(old?.count ?? 0)} -> ${String(entry.count)}). Append " | " and a one-line reason for this exception.`,
			);
		}
	}
	return [{ baseline: name.replace(/\.txt$/u, ""), total, problems }];
}

export function measure(cwd: string, revision: string | undefined): DebtCount[] {
	const listed =
		revision === undefined
			? new Set<string>()
			: new Set(
					git(["ls-tree", "--name-only", `${revision}:${BASELINE_DIRECTORY}`], cwd)
						.split("\n")
						.filter((name) => name !== ""),
				);
	return readdirSync(path.join(cwd, BASELINE_DIRECTORY))
		.filter((name) => name.endsWith(".txt"))
		.toSorted()
		.flatMap((name) => {
			const source = readFileSync(path.join(cwd, BASELINE_DIRECTORY, name), "utf8");
			let base: string | undefined;
			if (revision === undefined) {
				base = source;
			} else if (listed.has(name)) {
				base = git(["show", `${revision}:${BASELINE_DIRECTORY}/${name}`], cwd);
			}
			const counts = baselineCount(name, source, base);
			const count = counts[0];
			if (
				base !== undefined &&
				isDebt(base) &&
				count !== undefined &&
				count.problems.length === 0
			) {
				const before = baselineCount(name, base, base)[0]?.total ?? 0;
				if (count.total > before) {
					throw new Error(`${name} grew from ${String(before)} to ${String(count.total)}`);
				}
			}
			return counts;
		});
}

const SOURCE_ROOT = "server/application/src/main/java/de/tum/cit/aet/hephaestus";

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

const TABLE =
	/@(?:Table|JoinTable|CollectionTable)\(\s*name\s*=\s*"(?:\\")?(?<table>\w+)(?:\\")?"/gu;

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

function sources(cwd: string): JavaSource[] {
	const root = path.join(cwd, SOURCE_ROOT);
	if (!existsSync(root)) {
		throw new Error(`Missing Java source root ${root}`);
	}
	return javaFiles(root).map((file) => ({
		relative: path.relative(root, file),
		source: readFileSync(file, "utf8"),
	}));
}

// Read the base in one Git process. A text slice would truncate non-ASCII sources
// because cat-file reports byte counts.
function baseSources(cwd: string, revision: string): JavaSource[] {
	const files = git(["ls-tree", "-r", "--name-only", revision, "--", SOURCE_ROOT], cwd)
		.split("\n")
		.filter((file) => file.endsWith(".java"));
	if (files.length === 0) {
		return [];
	}
	const batch = execFileSync("git", ["cat-file", "--batch"], {
		cwd,
		env: environmentWithoutGitRepository(),
		maxBuffer: CAPTURE_LIMIT_BYTES,
		input: files.map((file) => `${revision}:${file}\n`).join(""),
	});
	let cursor = 0;
	return files.map((file) => {
		const start = batch.indexOf(10, cursor) + 1;
		const header = batch.toString("utf8", cursor, start - 1);
		const size = Number(header.split(" ")[2]);
		const end = start + size;
		if (!header.includes(" blob ") || !Number.isSafeInteger(size) || batch[end] !== 10) {
			throw new Error(`Cannot read ${file} at ${revision}`);
		}
		cursor = end + 1;
		return {
			relative: file.slice(SOURCE_ROOT.length + 1),
			source: batch.toString("utf8", start, end),
		};
	});
}

function reportShrinks(
	previous: ReadonlyMap<string, number>,
	current: ReadonlyMap<string, number>,
): void {
	for (const [key, before] of previous) {
		const after = current.get(key) ?? 0;
		if (after < before) {
			console.log(`${key}: ${String(before)} -> ${String(after)}`);
		}
	}
}

if (import.meta.main) {
	const cwd = process.cwd();
	const snapshot = process.argv.includes("--snapshot");
	const revision = snapshot ? undefined : debtBase(BASELINE_DIRECTORY, cwd);
	const counts = measure(cwd, revision);
	const files = sources(cwd);
	const current = verticalCounts(files);
	const found = counts.flatMap((count) => count.problems);
	if (revision !== undefined) {
		const previous = verticalCounts(baseSources(cwd, revision));
		found.push(...growth(previous, current));
		if (!process.argv.includes("--json")) {
			reportShrinks(previous, current);
		}
	}
	if (snapshot || process.argv.includes("--json")) {
		console.log(
			JSON.stringify({
				...Object.fromEntries(counts.map((count) => [count.baseline, count.total])),
				...metrics(leanness(files)),
				...Object.fromEntries([...current].toSorted(([a], [b]) => a.localeCompare(b))),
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
