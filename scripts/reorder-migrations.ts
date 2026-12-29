/**
 * Moves this branch's unreleased migrations after the newest migration on the base branch or main.
 *
 *   vp run db:reorder [--base <revision>]          rename out-of-order files with `git mv`
 *   vp run db:reorder --check [--base <revision>]  exit 1 and name the files, change nothing
 *
 * The rename also sorts after every `next/` file that a pull request in the merge queue adds: that
 * pull request merges first, and the merge group applies its file before this branch's. The check
 * reads the queue too; the pre-push hook reports when it cannot.
 *
 * `PR_BASE_REF` names the branch that the pull request merges into. For an `integration/` branch, the
 * files are compared with that branch alone (`integrationTarget`).
 *
 * Liquibase reads `next/` in filename order, and a released file never moves
 * (`docs/contributor/database-migration.mdx` § Changelog immutability policy). So a branch file that
 * sorts at or before the newest file on the base or main must take a later name. The rename keeps
 * the slug, the content and the relative order of the branch's files. The change set ids keep their
 * timestamps: Liquibase identifies a change set by id, author and file name together.
 */
import { execFileSync, spawnSync } from "node:child_process";
import { existsSync } from "node:fs";
import path from "node:path";
import { parseArgs } from "node:util";

import {
	CHANGELOG_DIRECTORY,
	NEXT_CHANGELOG_DIRECTORY,
	migrationFilename,
	migrationTime,
} from "./lib/changelog.ts";
import { environmentWithoutGitRepository } from "./lib/git-environment.ts";
import { asArray, asRecord, asString, parseJson } from "./lib/json.ts";
import { CAPTURE_LIMIT_BYTES } from "./lib/process.ts";

export interface Rename {
	readonly from: string;
	readonly to: string;
}

const slugOf = (file: string): string => path.posix.basename(file).slice(15, -".xml".length);

/**
 * The renames that put every branch file after the newest file of the base and of the merge queue,
 * in the branch's own order. Empty when the branch's earliest file already sorts last, so a second
 * run changes nothing.
 */
export function reorder(
	base: readonly string[],
	branch: readonly string[],
	now: number,
	queued: readonly string[] = [],
): Rename[] {
	return planReorder(base, branch, now, queued)?.renames ?? [];
}

function planReorder(
	base: readonly string[],
	branch: readonly string[],
	now: number,
	queued: readonly string[],
) {
	const history = new Set(base.map((file) => path.posix.basename(file)));
	const own = new Set(branch);
	const ahead = queued.filter((file) => !own.has(file)).map((file) => path.posix.basename(file));
	const newest = [...history, ...ahead].toSorted().at(-1);
	const mine = branch.toSorted();
	const first = mine[0];
	if (newest === undefined || first === undefined || path.posix.basename(first) > newest) {
		return;
	}
	const taken = [newest, ...mine];
	const renames = mine.map((from) => {
		const name = migrationFilename(slugOf(from), taken, now);
		taken.push(name);
		return { from, to: `${path.posix.dirname(from)}/${name}` };
	});
	return { newest, fromQueue: !history.has(newest), renames };
}

/** The `next/` names that one commit of `QUEUE_QUERY` lists; none when it has no such directory. */
function nextFilesAt(commit: unknown): string[] | undefined {
	if (commit === null || commit === undefined) {
		return undefined;
	}
	const { file } = asRecord(commit, "commit");
	if (file === null || file === undefined) {
		return [];
	}
	const tree = asRecord(asRecord(file, "file").object, "object");
	return asArray(tree.entries, "entries")
		.map((node) => asString(asRecord(node, "entry").name, "name"))
		.filter((name) => name.endsWith(".xml"))
		.map((name) => `${NEXT_CHANGELOG_DIRECTORY}/${name}`);
}

/**
 * The `next/` files of each entry in `main`'s merge queue, from the response to `QUEUE_QUERY`: at the
 * entry's merge-group commit, which holds `main` and every entry ahead, or before the queue builds one,
 * at the pull request's head. A directory listing holds every migration, however many files the pull
 * request changes, and also the base's, which sort no later.
 */
export function queuedMigrations(response: unknown): string[] {
	const data = asRecord(asRecord(response, "response").data, "data");
	const queue = asRecord(data.repository, "repository").mergeQueue;
	if (queue === null || queue === undefined) {
		return [];
	}
	const entries = asRecord(asRecord(queue, "mergeQueue").entries, "entries");
	return asArray(entries.nodes, "entries").flatMap((node) => {
		const entry = asRecord(node, "entry");
		const pullRequest = asRecord(entry.pullRequest, "pullRequest");
		const { headRef } = pullRequest;
		const branchTip =
			headRef === null || headRef === undefined ? undefined : asRecord(headRef, "headRef").target;
		// A deleted head branch leaves only the commit list, whose last commit is the head.
		const lastCommit = asArray(asRecord(pullRequest.commits, "commits").nodes, "commits").at(-1);
		const files =
			nextFilesAt(entry.headCommit) ??
			nextFilesAt(branchTip) ??
			nextFilesAt(
				lastCommit === undefined ? undefined : asRecord(lastCommit, "commit node").commit,
			);
		if (files === undefined) {
			throw new Error(
				`Queued pull request #${String(pullRequest.number)} has no commit to read its migrations from. Check them by hand.`,
			);
		}
		return files;
	});
}

const NEXT_FILES = "file(path:$path){object{... on Tree{entries{name}}}}";

const QUEUE_QUERY = `query($owner:String!,$name:String!,$path:String!){repository(owner:$owner,name:$name){mergeQueue(branch:"main"){entries(first:100){nodes{headCommit{${NEXT_FILES}} pullRequest{number headRef{target{... on Commit{${NEXT_FILES}}}} commits(last:1){nodes{commit{${NEXT_FILES}}}}}}}}}}`;

/** The `next/` files that the merge queue of a GitHub origin adds; none for any other remote. */
export function readQueue(cwd: string): string[] {
	const origin = spawnSync("git", ["remote", "get-url", "origin"], {
		cwd,
		encoding: "utf8",
		env: environmentWithoutGitRepository(),
		maxBuffer: CAPTURE_LIMIT_BYTES,
	});
	const repository = githubRepository(origin.status === 0 ? origin.stdout.trim() : "");
	if (repository === undefined) {
		return [];
	}
	const [owner = "", name = ""] = repository.split("/");
	const result = spawnSync(
		"gh",
		[
			"api",
			"graphql",
			"-f",
			`query=${QUEUE_QUERY}`,
			"-f",
			`owner=${owner}`,
			"-f",
			`name=${name}`,
			"-f",
			`path=${NEXT_CHANGELOG_DIRECTORY}`,
		],
		{ cwd, encoding: "utf8", maxBuffer: CAPTURE_LIMIT_BYTES },
	);
	if (result.status !== 0) {
		throw new Error(`Could not read the merge queue of ${repository}: ${result.stderr.trim()}`);
	}
	return queuedMigrations(parseJson(result.stdout));
}

/** The renames that would move a file that `main` or a release already has: never allowed. */
export function refusals(renames: readonly Rename[], released: ReadonlySet<string>): string[] {
	return renames.filter(({ from }) => released.has(from)).map(({ from }) => from);
}

function git(cwd: string, ...args: string[]): string[] {
	const stdout = execFileSync("git", args, {
		cwd,
		encoding: "utf8",
		maxBuffer: CAPTURE_LIMIT_BYTES,
		env: environmentWithoutGitRepository(),
	});
	return stdout.split("\n").filter(Boolean);
}

const changelogsAt = (cwd: string, revision: string, directory: string): string[] =>
	git(cwd, "ls-tree", "-r", "--name-only", `${revision}^{tree}`, "--", `${directory}/`);

/**
 * Whether a blob of a `next/` file is the one where HEAD left a revision. The branch did not add such a file, also when
 * main has removed it since. A file that the branch changed stays the branch's own.
 */
function inheritedFrom(cwd: string, revisions: readonly string[]) {
	const entries = new Set(
		revisions
			.flatMap((revision) => {
				// Unrelated histories have no merge base.
				const fork = spawnSync("git", ["merge-base", "HEAD", revision], {
					cwd,
					encoding: "utf8",
					env: environmentWithoutGitRepository(),
				});
				return fork.status === 0
					? git(
							cwd,
							"ls-tree",
							"-r",
							`${fork.stdout.trim()}^{tree}`,
							"--",
							`${NEXT_CHANGELOG_DIRECTORY}/`,
						)
					: [];
			})
			.map((entry) => entry.split(" ")[2]),
	);
	return (file: string, blob: string | undefined) => entries.has(`${blob ?? ""}\t${file}`);
}

/**
 * The remote-tracking name of the `integration/` branch that a change merges into, or undefined when main's order
 * applies. Such a branch reaches main through a pull request of its own, which main's order judges. A stacked layer's
 * base is no such branch, and an unknown base leaves main's order in force.
 */
export function integrationTarget(
	baseRef = process.env.PR_BASE_REF,
	cwd = process.cwd(),
	fetch = false,
): string | undefined {
	if (baseRef === undefined || !/^integration\/[\w./-]+$/u.test(baseRef)) {
		return undefined;
	}
	const ref = `refs/remotes/origin/${baseRef}`;
	if (fetch) {
		git(cwd, "fetch", "--no-tags", "--quiet", "origin", `+refs/heads/${baseRef}:${ref}`);
	}
	return hasCommit(cwd, ref) ? `origin/${baseRef}` : undefined;
}

/** The line that names what the order of the migrations was compared with. */
export const comparedWith = (target: string | undefined): string =>
	`Migration order: compared with ${target ?? "origin/main"}.`;

/**
 * The order problem for additions committed between the ownership base and HEAD. With a `target`, only the files on
 * that branch count; main's stay history that the change does not own.
 */
export function committedOrderProblem(
	eventBase: string,
	cwd: string,
	{
		queued = [],
		fetchMain = true,
		target,
	}: { queued?: readonly string[]; fetchMain?: boolean; target?: string | undefined } = {},
): string | undefined {
	const base = git(cwd, "rev-parse", "--verify", "--end-of-options", `${eventBase}^{commit}`)[0];
	if (base === undefined) {
		throw new Error("Could not resolve the event base.");
	}
	const changes = (revision: string, filter: string) =>
		git(
			cwd,
			"diff",
			"--no-renames",
			"--name-only",
			`--diff-filter=${filter}`,
			revision,
			"HEAD",
			"--",
			`${NEXT_CHANGELOG_DIRECTORY}/`,
		).filter(
			(file) => file.endsWith(".xml") && path.posix.dirname(file) === NEXT_CHANGELOG_DIRECTORY,
		);
	const added = changes(base, "A");
	if (added.length === 0) {
		return;
	}
	const mainRef = "refs/remotes/origin/main";
	if (fetchMain) {
		git(cwd, "fetch", "--no-tags", "--quiet", "origin", `+refs/heads/main:${mainRef}`);
	}
	// A local check can use an explicit base in a repository with no origin/main.
	const mainRevision = fetchMain || hasCommit(cwd, mainRef) ? mainRef : undefined;
	// A rerun can see a migration from this event already on main. Identical files are now history.
	const changedFromMain = new Set(
		mainRevision === undefined ? added : changes(mainRevision, "AMT"),
	);
	const revisions = mainRevision === undefined ? [base] : [mainRevision, base];
	const inherited = inheritedFrom(cwd, target === undefined ? revisions : [...revisions, target]);
	const pending = added.filter(
		(file) => changedFromMain.has(file) && !inherited(file, branchBlob(cwd, file)),
	);
	for (const file of pending) {
		migrationTime(file);
	}
	const history = (target === undefined ? revisions : [target]).flatMap((revision) =>
		changelogsAt(cwd, revision, NEXT_CHANGELOG_DIRECTORY).filter((file) => file.endsWith(".xml")),
	);
	const plan = planReorder(history, pending, 0, target === undefined ? queued : []);
	if (plan === undefined) {
		return;
	}
	return [
		`New migrations must sort after ${plan.newest}, the latest migration on ${target ?? "main or in the queue entry ahead"}.`,
		...plan.renames.map(({ from, to }) => `git mv -- ${from} ${to}`),
		target === undefined
			? "Commit and push the rename. Run `vp run db:reorder` to rename against the latest main and queue."
			: "Commit and push the rename.",
	].join("\n");
}

/**
 * The order problem inside an integration branch, without main: each migration of the branch must sort after the files
 * that the branch had when this name came in. It reads the whole first-parent history, so it needs no earlier run.
 */
export function branchHistoryProblem(head: string, cwd: string): string | undefined {
	const mainRef = "refs/remotes/origin/main";
	git(cwd, "fetch", "--no-tags", "--quiet", "origin", `+refs/heads/main:${mainRef}`);
	const nextAt = (revision: string) =>
		changelogsAt(cwd, revision, NEXT_CHANGELOG_DIRECTORY).filter((file) => file.endsWith(".xml"));
	// Every name that main ever added, so also a file that it has removed since.
	const fromMain = new Set(
		git(
			cwd,
			"log",
			"--no-renames",
			"--diff-filter=A",
			"--name-only",
			"--format=",
			mainRef,
			"--",
			`${NEXT_CHANGELOG_DIRECTORY}/`,
		),
	);
	const own = new Set(nextAt(head).filter((file) => !fromMain.has(file)));
	const problems: string[] = [];
	for (const commit of git(cwd, "rev-list", "--first-parent", head, "--not", mainRef)) {
		if (own.size === 0) {
			break;
		}
		const before = nextAt(`${commit}^1`);
		const known = new Set(before);
		const newest =
			before
				.map((file) => path.posix.basename(file))
				.toSorted()
				.at(-1) ?? "";
		for (const file of nextAt(commit)) {
			// The newest commit that added the name counts, so a rename repairs the order.
			if (!known.has(file) && own.delete(file) && path.posix.basename(file) <= newest) {
				problems.push(
					`${path.posix.basename(file)} came in with ${commit.slice(0, 10)} and must sort after ${newest}, which the branch had before it.`,
				);
			}
		}
	}
	// A file whose origin the history does not show has no proven order.
	problems.push(...[...own].map((file) => `No commit of the branch adds ${file}.`));
	return problems.length === 0 ? undefined : problems.join("\n");
}

/** The base's `next/` files, and the tracked or untracked ones the base does not have. */
export function migrations(
	base: string,
	cwd = process.cwd(),
): { base: string[]; branch: string[] } {
	const onBase = changelogsAt(cwd, base, NEXT_CHANGELOG_DIRECTORY);
	const known = new Set(onBase);
	const here = [
		...git(cwd, "ls-files", "--", `${NEXT_CHANGELOG_DIRECTORY}/`),
		...git(cwd, "ls-files", "--others", "--exclude-standard", "--", `${NEXT_CHANGELOG_DIRECTORY}/`),
	];
	return {
		base: onBase.filter((file) => file.endsWith(".xml")),
		// A file deleted from the worktree but not yet from the index is not this branch's migration.
		branch: [...new Set(here)].filter(
			(file) => file.endsWith(".xml") && !known.has(file) && existsSync(path.join(cwd, file)),
		),
	};
}

function hasCommit(cwd: string, revision: string): boolean {
	return (
		spawnSync(
			"git",
			["rev-parse", "--verify", "--quiet", "--end-of-options", `${revision}^{commit}`],
			{
				cwd,
				env: environmentWithoutGitRepository(),
				stdio: "ignore",
			},
		).status === 0
	);
}

/** Every changelog file on `base`, on `origin/main` or in a release tag. */
function releasedFiles(cwd: string, base: string): Set<string> {
	const revisions = [base, "origin/main", ...git(cwd, "tag", "--list", "v*")].filter((revision) =>
		hasCommit(cwd, revision),
	);
	return new Set(revisions.flatMap((revision) => changelogsAt(cwd, revision, CHANGELOG_DIRECTORY)));
}

/**
 * The committed blob, or the working tree's blob for a file that HEAD does not have yet.
 * Local edits to a committed collision can make it look like main's history.
 */
function branchBlob(cwd: string, file: string): string | undefined {
	const committed = spawnSync("git", ["rev-parse", "--verify", "--quiet", `HEAD:${file}`], {
		cwd,
		encoding: "utf8",
		env: environmentWithoutGitRepository(),
		maxBuffer: CAPTURE_LIMIT_BYTES,
	});
	return committed.status === 0 ? committed.stdout.trim() : git(cwd, "hash-object", "--", file)[0];
}

function branchOrder(
	base: string,
	cwd: string,
	queued: readonly string[],
	target = integrationTarget(undefined, cwd),
) {
	const found = migrations(base, cwd);
	const onMain =
		base !== "origin/main" && hasCommit(cwd, "origin/main")
			? changelogsAt(cwd, "origin/main", NEXT_CHANGELOG_DIRECTORY).filter((file) =>
					file.endsWith(".xml"),
				)
			: [];
	// A stacked head that merged main carries main's files, which its stack base lacks. A file identical to main's at the
	// same path is main's history. A different file at that path stays the branch's own, so the refusal below names it.
	const mainBlobs = new Map(
		onMain.map((file) => [file, git(cwd, "rev-parse", `origin/main:${file}`)[0]]),
	);
	const inherited = inheritedFrom(
		cwd,
		[base, "origin/main", ...(target === undefined ? [] : [target])].filter((revision) =>
			hasCommit(cwd, revision),
		),
	);
	const own = found.branch.filter((file) => {
		const blob = branchBlob(cwd, file);
		return !inherited(file, blob) && mainBlobs.get(file) !== blob;
	});
	if (target !== undefined) {
		const plan = planReorder(
			changelogsAt(cwd, target, NEXT_CHANGELOG_DIRECTORY).filter((file) => file.endsWith(".xml")),
			own,
			Date.now(),
			[],
		);
		return plan && { ...plan, where: `the newest on ${target}` };
	}
	const plan = planReorder([...found.base, ...onMain], own, Date.now(), queued);
	if (plan === undefined) {
		return;
	}
	const revision = onMain.some((file) => path.posix.basename(file) === plan.newest)
		? "origin/main"
		: base;
	const where = plan.fromQueue
		? "the newest that the merge queue adds"
		: `the newest on ${revision}`;
	return { ...plan, where };
}

/**
 * Stages the renames that put this branch's migrations after the base, main and the merge queue.
 * Throws before staging when a rename would move a file that the base, main or a release has.
 */
export function reorderMigrations(
	base: string,
	cwd = process.cwd(),
	queued: readonly string[] = [],
): Rename[] {
	const plan = branchOrder(base, cwd, queued);
	if (plan === undefined) {
		return [];
	}
	const { renames } = plan;
	const refused = refusals(renames, releasedFiles(cwd, base));
	if (refused.length > 0) {
		throw new Error(
			`Refusing to rename migrations that main or a release already has:\n${refused.join("\n")}\nRebase onto origin/main, or pass the base this branch starts from.`,
		);
	}
	const taken = renames.filter(({ to }) => existsSync(path.join(cwd, to)));
	if (taken.length > 0) {
		throw new Error(`These names already exist: ${taken.map(({ to }) => to).join(", ")}`);
	}
	for (const { from, to } of renames) {
		if (git(cwd, "ls-files", "--", from).length === 0) {
			git(cwd, "add", "--", from);
		}
		git(cwd, "mv", "--", from, to);
	}
	return renames;
}

/** The order problem for migrations that the local reorder command can see. */
export function orderProblem(
	base: string,
	cwd = process.cwd(),
	queued: readonly string[] = [],
): string | undefined {
	const plan = branchOrder(base, cwd, queued);
	if (plan === undefined) {
		return undefined;
	}
	const { newest, where, renames } = plan;
	return [
		`These migrations sort at or before ${newest}, ${where}:`,
		...renames.map(({ from }) => `  ${path.posix.basename(from)}`),
		"CI rejects them. Run `vp run db:reorder`, commit the rename, and push.",
	].join("\n");
}

/** The GitHub repository that a remote URL names, or undefined for any other remote. */
export function githubRepository(url: string): string | undefined {
	return /^(?:https:\/\/github\.com\/|git@github\.com:)(?<name>[^/]+\/[^/]+?)(?:\.git)?$/u.exec(url)
		?.groups?.name;
}

/**
 * A fork's `main` and tags can lag the main repository, so main's newest migrations would look like
 * this branch's own. Only a clone of the main repository renames.
 */
function refuseFork(cwd: string): void {
	const repository = githubRepository(git(cwd, "remote", "get-url", "origin")[0] ?? "");
	if (repository === undefined) {
		return;
	}
	const fork = spawnSync(
		"gh",
		["repo", "view", repository, "--json", "isFork", "--jq", ".isFork"],
		{
			cwd,
			encoding: "utf8",
			maxBuffer: CAPTURE_LIMIT_BYTES,
		},
	);
	if (fork.status !== 0 || fork.stdout.trim() !== "false") {
		throw new Error(
			`Cannot confirm that origin (${repository}) is the main repository. On a fork, ask a maintainer to reorder, or rename the file by hand after main's newest.`,
		);
	}
}

function main(): void {
	const { values } = parseArgs({
		options: {
			base: { type: "string", default: "origin/main" },
			check: { type: "boolean" },
			from: { type: "string" },
			branch: { type: "string" },
		},
	});
	const { base } = values;
	const cwd = git(process.cwd(), "rev-parse", "--show-toplevel")[0] ?? process.cwd();
	if (values.branch !== undefined) {
		if (values.check !== true) {
			throw new Error("--branch requires --check.");
		}
		console.log("Migration order: compared inside the branch, not with origin/main.");
		const problem = branchHistoryProblem(values.branch, cwd);
		if (problem !== undefined) {
			throw new Error(problem);
		}
		return;
	}
	if (values.from !== undefined) {
		if (values.check !== true) {
			throw new Error("--from requires --check.");
		}
		const target = integrationTarget(undefined, cwd, true);
		console.log(comparedWith(target));
		const problem = committedOrderProblem(values.from, cwd, { target });
		if (problem !== undefined) {
			throw new Error(problem);
		}
		return;
	}
	const target = integrationTarget(undefined, cwd, true);
	console.log(comparedWith(target));
	if (values.check === true) {
		const problem = orderProblem(base, cwd, target === undefined ? readQueue(cwd) : []);
		if (problem !== undefined) {
			console.error(problem);
			process.exitCode = 1;
			return;
		}
		console.log(`This branch's migrations sort after ${target ?? `${base} and the merge queue`}.`);
		return;
	}
	refuseFork(cwd);
	// A stale origin/main would make a file that main already has look like this branch's own.
	const fetched = spawnSync("git", ["fetch", "--quiet", "--tags", "origin", "main"], {
		cwd,
		stdio: "inherit",
		env: environmentWithoutGitRepository(),
	});
	if (fetched.status !== 0) {
		throw new Error("Could not fetch origin main and its tags. Fetch them, then run this again.");
	}
	const renames = reorderMigrations(base, cwd, target === undefined ? readQueue(cwd) : []);
	if (renames.length === 0) {
		console.log(
			`This branch's migrations already sort after ${target ?? `${base} and the merge queue`}; nothing to rename.`,
		);
		return;
	}
	for (const { from, to } of renames) {
		console.log(`${path.posix.basename(from)} -> ${path.posix.basename(to)}`);
	}
	console.log(
		"Staged the rename. Commit it. A local database that applied the old name needs `vp run dev:reset`.",
	);
}

if (import.meta.main) {
	try {
		main();
	} catch (error) {
		console.error(error instanceof Error ? error.message : String(error));
		process.exitCode = 1;
	}
}
