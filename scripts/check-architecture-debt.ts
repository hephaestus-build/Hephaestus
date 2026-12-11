import { execFileSync } from "node:child_process";
import { readdirSync, readFileSync } from "node:fs";
import path from "node:path";

import { environmentWithoutGitRepository } from "./lib/git-environment.ts";
import { CAPTURE_LIMIT_BYTES } from "./lib/process.ts";

/**
 * The architecture tests compare the code with these files, so a file always matches main. A change could still add a
 * violation and its line together. This gate compares each debt baseline with the pull request's base and fails when
 * its total rises. A line that moves to another file keeps the total, so a rename passes.
 */
export const BASELINE_DIRECTORY = "server/application/src/test/resources/architecture";

/** The first line of a baseline whose total may only fall. Other files there are allowlists with reasons. */
export const DEBT_MARKER = "# debt: shrink-only";

/** A line ends in ` x<count>` when it counts sites, and counts once otherwise. */
export function total(source: string): number {
	let sum = 0;
	for (const line of source.split("\n")) {
		const entry = line.trim();
		if (entry === "" || entry.startsWith("#")) {
			continue;
		}
		const count = / x(?<count>\d+)$/u.exec(entry);
		sum += count?.groups?.count === undefined ? 1 : Number(count.groups.count);
	}
	return sum;
}

export function isDebt(source: string): boolean {
	return source.split("\n", 1)[0]?.trim() === DEBT_MARKER;
}

export interface DebtCount {
	readonly baseline: string;
	readonly total: number;
	readonly base?: number;
}

/** A rename within a baseline preserves its total. */
export function problems(counts: readonly DebtCount[]): string[] {
	return counts
		.filter((count) => count.base !== undefined && count.total > count.base)
		.map(
			(count) =>
				`${count.baseline}: ${String(count.base)} -> ${String(count.total)}. Fix the new violation instead of listing it.`,
		);
}

function git(args: readonly string[], cwd: string): string {
	return execFileSync("git", args, {
		cwd,
		encoding: "utf8",
		env: environmentWithoutGitRepository(),
		maxBuffer: CAPTURE_LIMIT_BYTES,
	});
}

function baseRevision(cwd: string): string {
	const configured = process.env.PR_BASE_SHA;
	const base = configured === undefined || configured === "" ? "origin/main" : configured;
	try {
		return git(["rev-parse", "--verify", "--end-of-options", `${base}^{commit}`], cwd).trim();
	} catch (error) {
		throw new Error(
			`${BASELINE_DIRECTORY}: base ${base} is unavailable. Run git fetch origin main, or set PR_BASE_SHA to the checked-out base commit.`,
			{ cause: error },
		);
	}
}

export function baselineCount(name: string, source: string, base?: string): DebtCount[] {
	if (!isDebt(source)) {
		if (base !== undefined && isDebt(base)) {
			throw new Error(`${name}: restore the first line "${DEBT_MARKER}".`);
		}
		return [];
	}
	const baseline = name.replace(/\.txt$/u, "");
	return base === undefined
		? [{ baseline, total: total(source) }]
		: [{ baseline, total: total(source), base: total(base) }];
}

export function measure(cwd: string): DebtCount[] {
	const revision = baseRevision(cwd);
	const listed = new Set(
		git(["ls-tree", "--name-only", `${revision}:${BASELINE_DIRECTORY}`], cwd)
			.split("\n")
			.filter((name) => name !== ""),
	);
	return readdirSync(path.join(cwd, BASELINE_DIRECTORY))
		.filter((name) => name.endsWith(".txt"))
		.toSorted()
		.flatMap((name) => {
			const source = readFileSync(path.join(cwd, BASELINE_DIRECTORY, name), "utf8");
			const base = listed.has(name)
				? git(["show", `${revision}:${BASELINE_DIRECTORY}/${name}`], cwd)
				: undefined;
			return baselineCount(name, source, base);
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

function sources(cwd: string): { relative: string; source: string }[] {
	const root = path.join(cwd, SOURCE_ROOT);
	return javaFiles(root).map((file) => ({
		relative: path.relative(root, file),
		source: readFileSync(file, "utf8"),
	}));
}

if (import.meta.main) {
	const counts = measure(process.cwd());
	if (process.argv.includes("--json")) {
		console.log(
			JSON.stringify({
				...Object.fromEntries(counts.map((count) => [count.baseline, count.total])),
				...metrics(leanness(sources(process.cwd()))),
			}),
		);
	}
	const found = problems(counts);
	if (found.length > 0) {
		console.error(found.join("\n"));
		process.exit(1);
	}
	if (!process.argv.includes("--json")) {
		for (const count of counts) {
			console.log(`${count.baseline}: ${String(count.total)}`);
		}
	}
}
