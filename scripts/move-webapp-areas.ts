/**
 * Moves every area of the webapp to `webapp/src/areas/<area>/` and updates each path that names a moved file.
 *
 * `node scripts/move-webapp-areas.ts` moves the files of a clean checkout.
 * `node scripts/move-webapp-areas.ts --replay <branch> [<target>]` replays a branch from before the move onto the
 * target, `origin/main` by default, as `<branch>-over-move`. It keeps the original branch and does not push.
 *
 * Delete this when the open branches are replayed, by 2026-12-27, with everything that serves only the move:
 * `lib/webapp-area-paths.ts`, `webapp-areas-move.json`, their calls in `check-webapp-areas.ts`, `visual-review.ts`,
 * `owned-interaction-ledger.ts` and `webapp/tools/bundle-budget/compare.ts`, and their tests; their two lines in
 * `.github/workflows/cicd.yml`; `rewrite` in `lib/debt-ratchet.ts`; and `baseId`, `place`, `inHeadIds` and the even
 * choice of stories in `visual-review.ts`.
 */
import { execFileSync } from "node:child_process";
import {
	existsSync,
	mkdirSync,
	mkdtempSync,
	readFileSync,
	readdirSync,
	renameSync,
	rmdirSync,
	symlinkSync,
	writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";

import { asRecord, parseJson, readJsonFileSync } from "./lib/json.ts";
import { CAPTURE_LIMIT_BYTES } from "./lib/process.ts";
import { areaPath, inAreaDebt, inAreaPaths } from "./lib/webapp-area-paths.ts";

const CHECKOUT = path.resolve(import.meta.dirname, "..");
const SOURCE = "webapp/src/";
const MODULES = ["node_modules", "webapp/node_modules"];
const TEXT = /\.(?:tsx?|mts|json|jsonc|mdx?|css|ya?ml)$/u;
/** These name old paths on purpose. */
const KEPT =
	/(?:^|\/)CHANGELOG|^\.changeset\/|^docs\/decisions\/|^scripts\/(?:webapp-areas|feedback-eval\/|move-webapp-areas|lib\/webapp-area-paths|check-webapp-areas)|^(?:extension|figma-plugin)\/(?:src\/|\.oxlintrc)|^webapp\/src\/(?:api\/|routeTree)/u;

const git = (cwd: string, ...args: string[]) =>
	execFileSync("git", args, { cwd, encoding: "utf8", maxBuffer: CAPTURE_LIMIT_BYTES }).trim();

const moved = (file: string) =>
	file.startsWith(SOURCE) ? SOURCE + areaPath(file.slice(SOURCE.length)) : file;

/** The files that name areas or component folders in their own way. */
const OWN_FORM = new Map<string, (text: string) => string>([
	["scripts/baselines/webapp-areas.json", inAreaDebt],
	[
		// An area that has moved has no entries left.
		"scripts/webapp-areas.json",
		(text) => {
			const { base } = asRecord(parseJson(text), "scripts/webapp-areas.json");
			const areas = Object.keys(
				asRecord(
					readJsonFileSync(path.join(CHECKOUT, "scripts/webapp-areas-move.json")),
					"scripts/webapp-areas-move.json",
				),
			);
			return JSON.stringify(
				Object.fromEntries(areas.map((area) => [area, area === "base" ? base : {}])),
			);
		},
	],
	[
		// Its test wants the keys sorted, and new paths change their order.
		"webapp/tools/owned-interaction-baseline.json",
		(text) =>
			JSON.stringify(
				Object.fromEntries(
					Object.entries(
						asRecord(parseJson(inAreaPaths(text)), "webapp/tools/owned-interaction-baseline.json"),
					).toSorted(([a], [b]) => (a < b ? -1 : 1)),
				),
			),
	],
	[
		// Its keys start below `src/components/`, or with `areas/`.
		"webapp/tools/oxlint/rules/no-flat-query-props.ts",
		(text) =>
			text.replaceAll(/(?<=\[\s*")[\w/-]+\.tsx(?=",)/gu, (file) =>
				areaPath(`components/${file}`).replace(/^components\//u, ""),
			),
	],
]);

/** A relative path in a string literal that names a tracked file, as it must read after the move. */
function relativePaths(file: string, text: string, files: ReadonlySet<string>): string {
	return text.replaceAll(
		/(?<quote>["'`])(?<name>\.{1,2}\/[^"'`\s?]+)(?<query>\?[^"'`\s]*)?\k<quote>/gu,
		(whole: string, quote: string, name: string, query: string | undefined) => {
			const old = path.posix.join(path.posix.dirname(file), name);
			const suffix = ["", ".ts", ".tsx"].find((end) => files.has(old + end));
			if (suffix === undefined) {
				return whole;
			}
			const target = moved(old + suffix).slice(0, suffix.length === 0 ? undefined : -suffix.length);
			const from = path.posix.dirname(moved(file));
			const relative = path.posix.relative(from, target);
			const next = relative.startsWith(".") ? relative : `./${relative}`;
			if (next === path.posix.normalize(name) || next === name) {
				return whole;
			}
			const inSource = file.startsWith(SOURCE) && target.startsWith(SOURCE);
			return `${quote}${inSource && next.startsWith("../") ? `@/${target.slice(SOURCE.length)}` : next}${query ?? ""}${quote}`;
		},
	);
}

/** Moves the files of a checkout and formats them. Returns how many files changed. */
function move(root: string): number {
	const files = git(root, "ls-files", "-z").split("\0").filter(Boolean);
	const known = new Set(files);
	const changed: string[] = [];
	const places = new Map<string, string>();
	for (const file of files) {
		const next = moved(file);
		const other = places.get(next);
		if (other !== undefined) {
			throw new Error(`${file} and ${other} both move to ${next}.`);
		}
		places.set(next, file);
		let text: string | undefined;
		const ownForm = OWN_FORM.get(file);
		if (
			TEXT.test(file) &&
			(ownForm !== undefined || !KEPT.test(file)) &&
			existsSync(path.join(root, file))
		) {
			const before = readFileSync(path.join(root, file), "utf8");
			const after = ownForm?.(before) ?? relativePaths(file, inAreaPaths(before), known);
			text = after === before ? undefined : after;
		}
		if (next !== file) {
			mkdirSync(path.dirname(path.join(root, next)), { recursive: true });
			renameSync(path.join(root, file), path.join(root, next));
		}
		if (text !== undefined) {
			writeFileSync(path.join(root, next), text);
		}
		if (text !== undefined || next !== file) {
			changed.push(next);
		}
	}
	// Git keeps no folder, so remove the ones that the move emptied.
	for (const file of files) {
		let folder = path.dirname(path.join(root, file));
		while (existsSync(folder) && readdirSync(folder).length === 0) {
			rmdirSync(folder);
			folder = path.dirname(folder);
		}
	}
	const format = changed.filter((file) => /\.(?:tsx?|mts|json)$/u.test(file));
	// With no file, `vp fmt` formats the whole tree.
	if (format.length > 0) {
		execFileSync("vp", ["fmt", ...format], { cwd: root, stdio: ["ignore", "ignore", "inherit"] });
	}
	return changed.length;
}

/** Moves each commit of the branch by itself, so Git compares files at the same place when it rebases them. */
function replay(branch: string, target: string): void {
	const result = `${branch}-over-move`;
	const unfinished = `${branch}-moved`;
	// The rebase runs in another checkout, where a name such as HEAD is another commit.
	const onto = git(CHECKOUT, "rev-parse", "--verify", `${target}^{commit}`);
	if (git(CHECKOUT, "ls-tree", "--name-only", onto, "webapp/src/areas/mentor/feedback") === "") {
		throw new Error(`${target} is from before the move. Run git fetch origin main.`);
	}
	for (const name of [result, unfinished]) {
		if (git(CHECKOUT, "for-each-ref", `refs/heads/${name}`) !== "") {
			throw new Error(`The branch ${name} exists already. Rename or delete it first.`);
		}
	}
	const fork = git(CHECKOUT, "merge-base", branch, onto);
	const commits = git(CHECKOUT, "rev-list", "--reverse", `${fork}..${branch}`)
		.split("\n")
		.filter(Boolean);
	if (git(CHECKOUT, "rev-list", "--merges", `${fork}..${branch}`) !== "") {
		throw new Error(`${branch} has merge commits. Rebase it onto ${fork} first.`);
	}
	const scratch = mkdtempSync(path.join(tmpdir(), "webapp-areas-"));
	const tree = path.join(scratch, "checkout");
	git(CHECKOUT, "worktree", "add", "--detach", tree, fork);
	try {
		for (const modules of MODULES) {
			symlinkSync(path.join(CHECKOUT, modules), path.join(tree, modules));
		}
		let parent = fork;
		let start = fork;
		for (const commit of [fork, ...commits]) {
			git(tree, "read-tree", "-u", "--reset", commit);
			move(tree);
			git(tree, "add", "-A");
			git(tree, "rm", "--cached", "-q", "--ignore-unmatch", ...MODULES);
			const [name = "", email = "", date = ""] = git(
				tree,
				"show",
				"-s",
				"--format=%an%n%ae%n%aI",
				commit,
			).split("\n");
			parent = execFileSync(
				"git",
				["commit-tree", git(tree, "write-tree"), "-p", parent, "-F", "-"],
				{
					cwd: tree,
					encoding: "utf8",
					input: git(tree, "show", "-s", "--format=%B", commit),
					env: {
						...process.env,
						GIT_AUTHOR_NAME: name,
						GIT_AUTHOR_EMAIL: email,
						GIT_AUTHOR_DATE: date,
					},
				},
			).trim();
			start = commit === fork ? parent : start;
		}
		git(tree, "reset", "--hard", parent);
		try {
			git(tree, "rebase", "--onto", onto, start);
		} catch {
			git(tree, "branch", unfinished, parent);
			console.error(
				`${branch} conflicts with ${target}. ${unfinished} has its commits at their new places. Continue there:\n  git switch ${unfinished} && git rebase --onto ${onto} ${start}`,
			);
			process.exitCode = 1;
			return;
		}
		git(tree, "branch", result, "HEAD");
	} finally {
		git(CHECKOUT, "worktree", "remove", "--force", tree);
		rmdirSync(scratch);
	}
	const kept = git(CHECKOUT, "rev-list", "--count", `${onto}..${result}`);
	console.log(`${result}: ${kept} of ${commits.length} commits on ${target}.`);
	console.log(
		"Type-check it before you push: the replay moves files, not exports. The levels of the practice profile, such as practiceLevel, are now in components/practice-vocabulary/practice-profile-address.ts.",
	);
}

if (import.meta.main) {
	const [mode, branch, target = "origin/main"] = process.argv.slice(2);
	if (mode === "--replay" && branch !== undefined) {
		replay(branch, target);
	} else if (git(CHECKOUT, "status", "--porcelain") === "") {
		console.log(`${move(CHECKOUT)} files moved or changed.`);
	} else {
		throw new Error("Commit or remove your changes first: the move needs a clean checkout.");
	}
}
