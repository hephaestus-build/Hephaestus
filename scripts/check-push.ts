import { execFileSync, spawn, spawnSync } from "node:child_process";
import { once } from "node:events";
import { existsSync, readFileSync } from "node:fs";
import path from "node:path";

import {
	changedPaths,
	mergeBase,
	parseBase,
	pathFilters,
	scopesFor,
	type Scope,
} from "./check-affected.ts";
import {
	type ChangelogSnapshot,
	LEGACY_OWNER_POLICIES,
	MASTER_CHANGELOG,
	snapshot,
	violations,
} from "./check-changelog-immutability.ts";
import { isFormattedJava, NOT_CHECKED } from "./check-java-format.ts";
import { matchesAny } from "./find-unnamed-paths.ts";
import { CHANGELOG_DIRECTORY, NEXT_CHANGELOG_DIRECTORY } from "./lib/changelog.ts";
import { environmentWithoutGitRepository } from "./lib/git-environment.ts";
import { findModelAttribution } from "./lib/model-attribution.ts";
import { CAPTURE_LIMIT_BYTES, repositoryCli } from "./lib/process.ts";
import { formatGlobs, oxlintTargets, PUSH_CHECK_ENV, pushChecks } from "./lib/push-gates.ts";
import { localReleaseNoteProblems } from "./release-note-rules.ts";
import {
	committedOrderProblem,
	comparedWith,
	integrationTarget,
	readQueue,
} from "./reorder-migrations.ts";

const allScopes = Object.keys(pushChecks).filter((scope): scope is keyof typeof pushChecks =>
	Object.hasOwn(pushChecks, scope),
);
const instructionPath = /^(?:\.agents|\.claude)\/|(?:^|\/)(?:AGENTS|CLAUDE)\.md$/u;

// The CI path filters that select a tree's jobs, and the push scope that runs that tree's checks.
const ciTrees = {
	server: "server",
	docs: "docs",
	extension: "extension",
	webapp: "webapp",
} as const;

/** The CI path filters, or undefined when `cicd.yml` cannot be read and every scope must run. */
function ciFilters(): Record<string, string[]> | undefined {
	try {
		const workflow = path.join(import.meta.dirname, "..", ".github", "workflows", "cicd.yml");
		return pathFilters(readFileSync(workflow, "utf8"));
	} catch {
		return undefined;
	}
}

/**
 * Repository tooling, plus each tree whose CI path filter names the file: what pull request CI runs
 * for it. Without the filters, every scope.
 */
export function toolingScopes(
	file: string,
	filters: Record<string, string[]> | undefined,
): Exclude<Scope, "full">[] | undefined {
	if (filters === undefined) {
		return undefined;
	}
	const trees = Object.entries(ciTrees).flatMap(([filter, scope]) =>
		(filters[filter] ?? []).some(
			(glob) => !glob.startsWith("!") && path.posix.matchesGlob(file, glob),
		)
			? [scope]
			: [],
	);
	return ["agents", ...trees];
}

// One push can name thousands of files. All scope decisions use the same workflow.
const workflowFilters = ciFilters();

export function pushScopes(
	paths: string[] | undefined,
	filters = workflowFilters,
): Exclude<Scope, "full">[] {
	const selected = new Set<Exclude<Scope, "full">>();
	if (paths === undefined) {
		return allScopes;
	}
	for (const file of paths) {
		if (file.startsWith("scripts/") && !/^scripts\/ci-[^/]+\.ts$/u.test(file)) {
			const scopes = toolingScopes(file, filters);
			if (scopes === undefined) {
				return allScopes;
			}
			for (const scope of scopes) {
				selected.add(scope);
			}
			continue;
		}
		if (
			file.startsWith(".github/") ||
			/^scripts\/ci-[^/]+\.ts$/u.test(file) ||
			instructionPath.test(file)
		) {
			selected.add("agents");
			selected.add("docs");
			continue;
		}
		const scopes = scopesFor([file]);
		if (scopes.includes("full")) {
			return allScopes;
		}
		for (const scope of scopes) {
			if (scope !== "full") {
				selected.add(scope);
			}
		}
	}
	return [...selected].toSorted();
}

/**
 * Why the push checks cover what they cover, for the hook's first line: a contributor who sees every scope
 * selected can tell which file did it, or that no merge base was found.
 */
export function pushScopeReason(paths: string[] | undefined): string {
	if (paths === undefined) {
		return `all scopes (${allScopes.join(", ")}), because no merge base was found`;
	}
	const scopes = pushScopes(paths);
	if (scopes.length === allScopes.length) {
		const escalating = paths.find((file) => pushScopes([file]).length === allScopes.length);
		if (escalating !== undefined) {
			return `all scopes (${scopes.join(", ")}), because ${escalating} selects them`;
		}
	}
	return scopes.length === 0 ? "no scopes" : `scopes ${scopes.join(", ")}`;
}

/** One process of the hook: the arguments of `node`, and the name that a failure shows. */
export interface PushCheck {
	name: string;
	args: string[];
	/** Whether the exit status `NOT_CHECKED` lets the push go on. For any other check it is a failure. */
	maySkip?: true;
}

/** The text checks of the scopes that the paths select, each one once. */
export function textChecks(paths: string[] | undefined): PushCheck[] {
	return [...new Set(pushScopes(paths).flatMap((scope) => pushChecks[scope]))].map((name) => ({
		name,
		args: name.split(" "),
	}));
}

const script = /\.[cm]?[jt]sx?$/u;
// Ignored files are no error: the configuration of each tool decides, as it does in CI.
const ignoredAreFine = "--no-error-on-unmatched-pattern";
// The command line of Windows holds 32,767 characters.
const FILES_PER_PROCESS = 200;

/**
 * Format and lint for the changed files alone, with the configuration that CI uses for the whole tree. The lint of the
 * web app and the extension also type-checks these files.
 */
export function fileChecks(paths: string[] | undefined, cwd = process.cwd()): PushCheck[] {
	const files = (paths ?? []).filter((file) => existsSync(path.join(cwd, file)));
	const cli = repositoryCli();
	const inTree = (tree: string) =>
		files
			.filter((file) => file.startsWith(`${tree}/`) && script.test(file))
			.map((file) => file.slice(tree.length + 1));
	const selections: (PushCheck & { files: string[] })[] = [
		{
			name: "format (repair: vp run format)",
			args: [cli, "fmt", "--check", ignoredAreFine],
			files: files.filter((file) => matchesAny(file, Object.values(formatGlobs).flat())),
		},
		{
			name: "Java format (repair: vp run format)",
			args: ["scripts/check-java-format.ts"],
			maySkip: true,
			files: files.filter((file) => isFormattedJava(file)),
		},
		{
			name: "lint",
			args: [cli, "exec", "oxlint", ignoredAreFine],
			files: files.filter(
				(file) =>
					script.test(file) &&
					oxlintTargets.some((target) => file === target || file.startsWith(`${target}/`)),
			),
		},
		...["webapp", "extension"].map((tree) => ({
			name: `lint of ${tree}/`,
			args: [cli, "-C", tree, "lint", ignoredAreFine],
			files: inTree(tree),
		})),
		{
			name: "Markdown lint",
			args: [cli, "-C", "docs", "exec", "markdownlint-cli2", "--no-globs"],
			files: files
				.filter((file) => /^(?:docs|load-tests)\/.+\.mdx?$/u.test(file))
				.map((file) => path.posix.relative("docs", file)),
		},
	];
	return selections.flatMap(({ name, args, maySkip, files: selected }) =>
		Array.from({ length: Math.ceil(selected.length / FILES_PER_PROCESS) }, (_, index) => ({
			name,
			...(maySkip === undefined ? {} : { maySkip }),
			args: [
				...args,
				...selected.slice(index * FILES_PER_PROCESS, (index + 1) * FILES_PER_PROCESS),
			],
		})),
	);
}

/** Runs one check, prints what it wrote unless it passed, and returns whether the push may go on. */
async function allows({ name, args, maySkip }: PushCheck): Promise<boolean> {
	const started = Date.now();
	const child = spawn(process.execPath, args, {
		stdio: ["ignore", "pipe", "pipe"],
		// A pinned tool that is not in the cache fails the check: a push downloads nothing.
		env: { ...environmentWithoutGitRepository(), [PUSH_CHECK_ENV]: "true" },
	});
	const output: Buffer[] = [];
	for (const stream of [child.stdout, child.stderr]) {
		stream.on("data", (chunk: Buffer) => {
			output.push(chunk);
		});
	}
	await once(child, "close");
	let outcome = "FAILED";
	if (child.exitCode === 0) {
		outcome = "passed";
	} else if (maySkip === true && child.exitCode === NOT_CHECKED) {
		outcome = "skipped";
	}
	console.log(`${outcome}  ${name}  ${Math.round((Date.now() - started) / 1000)} s`);
	if (outcome !== "passed") {
		console.log(Buffer.concat(output).toString("utf8").trimEnd());
	}
	return outcome !== "FAILED";
}

// Each check is one process that mostly waits for the disk; more at once slow each other on a busy machine.
const PARALLEL_CHECKS = 4;

/** Runs every check, a few at a time, and returns the names of those that failed. */
export async function failedChecks(checks: readonly PushCheck[]): Promise<string[]> {
	const waiting = [...checks];
	const failed = new Set<string>();
	await Promise.all(
		Array.from({ length: PARALLEL_CHECKS }, async () => {
			for (let check = waiting.shift(); check !== undefined; check = waiting.shift()) {
				if (!(await allows(check))) {
					failed.add(check.name);
				}
			}
		}),
	);
	return [...failed].toSorted();
}

/**
 * What the changelog guard in ci-security-scan.yml would refuse: a change to a released change set, or a new raw
 * SQL or custom change set without a rollback, or a new exception to the owner policy rule.
 */
export function changelogProblems(
	paths: readonly string[],
	base: string,
	read: (revision: string) => ChangelogSnapshot = snapshot,
	ordered = true,
): string[] {
	if (
		!paths.some(
			(file) =>
				file.startsWith(`${CHANGELOG_DIRECTORY}/`) ||
				file === MASTER_CHANGELOG ||
				file === LEGACY_OWNER_POLICIES,
		)
	) {
		return [];
	}
	return violations(read(base), read("HEAD"), { ordered });
}

/** The commits since the base whose message `Validate PR` would refuse, each with the reason. It reads each commit of the pull request, so this does too. */
export function commitMessageProblems(base: string, cwd = process.cwd()): string[] {
	return execFileSync("git", ["log", "-z", "--format=%h %B", `${base}..HEAD`], {
		cwd,
		encoding: "utf8",
		env: environmentWithoutGitRepository(),
		maxBuffer: CAPTURE_LIMIT_BYTES,
	})
		.split("\0")
		.flatMap((commit) => {
			const [sha = ""] = commit.split(" ", 1);
			return findModelAttribution(commit.slice(sha.length + 1)).map(
				(reason) => `The message of commit ${sha} has ${reason}. Reword it.`,
			);
		});
}

/**
 * The base revision, whether the run only prints what it would select, and the head of the remote
 * branch when the pre-push hook passes one.
 */
export function parsePushArguments(args: readonly string[]): {
	base: string;
	plan: boolean;
	since?: string;
} {
	const usage = new Error(
		"Usage: vp run check:push [--base <revision>] [--since <commit>] [--plan]",
	);
	const rest = args.filter((arg) => arg !== "--plan");
	const at = rest.indexOf("--since");
	const since = at === -1 ? undefined : rest[at + 1];
	if (at !== -1 && (since === undefined || since.startsWith("-"))) {
		throw usage;
	}
	try {
		return {
			base: parseBase(at === -1 ? rest : rest.toSpliced(at, 2)),
			plan: args.includes("--plan"),
			...(since === undefined ? {} : { since }),
		};
	} catch {
		throw usage;
	}
}

/** What a push from this checkout selects. `main` runs it, and `--plan` only prints it. */
export interface PushPlan {
	base: string;
	head: string;
	/** The merge base with `base`, or undefined when there is none and every scope is selected. */
	shared: string | undefined;
	paths: string[] | undefined;
	/**
	 * The merge base with the head of the remote branch, when the hook passed that head and this
	 * checkout has it. The paths and the commit messages then start there: the remote branch already
	 * holds everything before it, from a push that ran these checks.
	 */
	from: string | undefined;
	/** Where the commits start whose messages the hook reads: `from`, or else `shared`. */
	messagesSince: string | undefined;
	/** Every path that differs from `base`. The migration and changelog checks select on these. */
	branchPaths: string[] | undefined;
	/** Whether uncommitted or untracked changes contributed to the paths. */
	dirty: boolean;
	scopes: string[];
	reason: string;
	checks: PushCheck[];
	/** Whether the push changes a migration, so the hook checks the order against the live queue. */
	migrations: boolean;
	/** Whether the hook compares the changelog with the merge base. */
	changelog: boolean;
}

export function pushPlan(base: string, cwd = process.cwd(), since?: string): PushPlan {
	let shared: string | undefined;
	let paths: string[] | undefined;
	let from: string | undefined;
	let branchPaths: string[] | undefined;
	try {
		// A head that this checkout does not have, or that shares no commit with it, selects as a first push does.
		from = since === undefined ? undefined : mergeBase(since, cwd);
	} catch {
		from = undefined;
	}
	try {
		shared = mergeBase(base, cwd);
		branchPaths = changedPaths(base, cwd);
		paths = from === undefined ? branchPaths : changedPaths(from, cwd);
	} catch {
		// No usable merge base: every scoped check runs, as the hook announces.
	}
	// A repository without a commit has no HEAD; the plan then says so instead of failing.
	const read = (...args: string[]) => {
		try {
			return execFileSync("git", args, {
				cwd,
				encoding: "utf8",
				maxBuffer: CAPTURE_LIMIT_BYTES,
				stdio: ["ignore", "pipe", "ignore"],
			}).trim();
		} catch {
			return "";
		}
	};
	return {
		base,
		head: read("rev-parse", "HEAD"),
		shared,
		paths,
		from,
		messagesSince: from ?? shared,
		branchPaths,
		dirty: read("status", "--porcelain", "--untracked-files=normal") !== "",
		scopes: pushScopes(paths),
		reason: pushScopeReason(paths),
		checks: [...fileChecks(paths, cwd), ...textChecks(paths)],
		migrations:
			branchPaths?.some((file) => file.startsWith(`${NEXT_CHANGELOG_DIRECTORY}/`)) === true,
		changelog: branchPaths !== undefined && shared !== undefined,
	};
}

const listed = (items: readonly string[]) => (items.length === 0 ? "none" : items.join(", "));

/** The plan as the lines that `vp run check:push --plan` prints. */
export function formatPlan(plan: PushPlan): string {
	return [
		"Push plan. It selects what the pre-push hook would run now; it certifies nothing, and the hook still runs every check.",
		`Base: ${plan.base}, merge base ${plan.shared === undefined ? "none (every scope is selected)" : plan.shared.slice(0, 10)}`,
		`Head: ${plan.head === "" ? "unknown" : plan.head.slice(0, 10)}${plan.dirty ? ", with uncommitted or untracked changes" : ", clean"}`,
		...(plan.from === undefined
			? []
			: [`Remote branch: paths and commit messages since ${plan.from.slice(0, 10)}`]),
		`Changed paths: ${plan.paths === undefined ? "unknown" : plan.paths.length}`,
		`Scopes: ${listed(plan.scopes)}${/, because .+$/u.exec(plan.reason)?.[0] ?? ""}`,
		`Checks: ${listed([...new Set(plan.checks.map(({ name }) => name))])}`,
		`Migration order: ${plan.migrations ? "checked at push" : "not applicable"}`,
		`Changelog immutability: ${plan.changelog ? "checked at push, against the merge base" : "not applicable"}`,
		"Release-note rules and commit messages: checked at push",
	].join("\n");
}

function migrationBase(base: string): string {
	const configured = process.env.PR_BASE_SHA;
	if (configured === undefined) {
		return base;
	}
	if (/^[\da-f]{40}$/iu.test(configured)) {
		const resolved = spawnSync(
			"git",
			["rev-parse", "--verify", "--quiet", "--end-of-options", `${configured}^{commit}`],
			{ encoding: "utf8", env: environmentWithoutGitRepository(), maxBuffer: CAPTURE_LIMIT_BYTES },
		);
		if (resolved.status === 0) {
			return resolved.stdout.trim();
		}
	}
	console.log(
		"Ignoring PR_BASE_SHA for migration order. It must be a 40-character SHA of a local Git commit.",
	);
	return base;
}

/** Where the selected paths start, for the hook's first line. Empty without a merge base. */
function startOfSelection({ base, shared, from }: PushPlan): string {
	if (shared === undefined) {
		return "";
	}
	return from === undefined
		? ` since ${shared.slice(0, 10)}, the merge base with ${base}`
		: ` since ${from.slice(0, 10)}, which the remote branch already has`;
}

async function main(): Promise<void> {
	const { base, plan: planOnly, since: remoteHead } = parsePushArguments(process.argv.slice(2));
	const plan = pushPlan(base, process.cwd(), remoteHead);
	if (planOnly) {
		console.log(formatPlan(plan));
		return;
	}
	const { paths, shared, branchPaths } = plan;
	if (shared === undefined) {
		console.log(
			`No usable merge base with ${base}; running every text check without fetching. CI formats and lints the changed files.`,
		);
	}
	const since = startOfSelection(plan);
	console.log(
		`Push checks for ${paths === undefined ? "every changed path" : `${paths.length} changed ${paths.length === 1 ? "path" : "paths"}`}${since}: ${plan.reason}.`,
	);
	const refusals: string[] = [];
	const target = integrationTarget();
	// First, because it takes milliseconds and otherwise fails only in the merge queue.
	if (plan.migrations) {
		const ownershipBase = migrationBase(base);
		let queued: string[] = [];
		console.log(comparedWith(target));
		try {
			queued = target === undefined ? readQueue(process.cwd()) : [];
		} catch (error) {
			console.log(
				`The merge queue was not read. Checking migration order against the local base and main. ${error instanceof Error ? error.message : String(error)}`,
			);
		}
		const problem = committedOrderProblem(ownershipBase, process.cwd(), {
			queued,
			fetchMain: false,
			target,
		});
		if (problem !== undefined) {
			refusals.push(problem);
		}
	}
	// Milliseconds, and otherwise CI's. Against the merge base, not the tip of the base, so that a branch behind
	// main is not blamed for main's newer migrations.
	if (plan.changelog && branchPaths !== undefined && shared !== undefined) {
		const problems = changelogProblems(branchPaths, shared, snapshot, target === undefined);
		if (problems.length > 0) {
			refusals.push(
				...problems,
				`These compare against the merge base with ${base}; if it is stale, fetch it. A manual \`vp run check:push --base <branch>\` checks against the branch that you merge into.`,
			);
		}
	}
	if (plan.messagesSince !== undefined) {
		refusals.push(...commitMessageProblems(plan.messagesSince));
	}
	// Also milliseconds, and otherwise CI's: a change to shipped code needs a changeset even when the
	// push changes no .changeset file, which is when verify-changesets.ts does not run.
	const releaseNotes = localReleaseNoteProblems(process.cwd(), base);
	if (releaseNotes.length > 0) {
		refusals.push(
			...releaseNotes,
			`These compare against the merge base with ${base}; if it is stale, run \`git fetch origin main\` and push again.`,
		);
	}
	if (refusals.length > 0) {
		console.error(refusals.join("\n"));
		process.exitCode = 1;
		return;
	}
	if (plan.checks.length === 0) {
		console.log("No changes detected; no push checks ran.");
		return;
	}
	const failed = await failedChecks(plan.checks);
	if (failed.length > 0) {
		console.error(
			`${failed.length} push ${failed.length === 1 ? "check" : "checks"} failed: ${failed.join(", ")}`,
		);
		process.exitCode = 1;
		return;
	}
	console.log(
		"Push checks passed. They read text and check the format and lint of the changed files. CI compiles, builds and tests.",
	);
}

if (import.meta.main) {
	await main();
}
