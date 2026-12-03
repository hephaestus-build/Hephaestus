/**
 * Installs a dispatcher for each tracked hook during install, and warns when this worktree's hooks would not run.
 *
 * Git runs the hooks in the common `hooks` directory of a clone for every worktree when `core.hooksPath` is unset, and
 * it starts each hook in the root of the worktree it runs in. The dispatcher runs that worktree's tracked
 * `.vite-hooks/<hook>`, so each worktree runs its own hooks from its first checkout. `core.hooksPath` is not used: it is
 * shared by every worktree, and a tool that rewrites a relative value to an absolute one, as Claude Code's agent
 * worktrees do, sends every worktree to one checkout's hooks (ADR 0040).
 */
import { execFileSync } from "node:child_process";
import {
	chmodSync,
	existsSync,
	lstatSync,
	mkdirSync,
	readFileSync,
	readdirSync,
	realpathSync,
	renameSync,
	type Stats,
	statSync,
	writeFileSync,
} from "node:fs";
import path from "node:path";

import { CAPTURE_LIMIT_BYTES } from "./lib/process.ts";

export const HOOKS_DIR = ".vite-hooks";

/** The line that marks a hook file as this repository's dispatcher: an install replaces only its own files. */
export const DISPATCHER_MARK = "# Hephaestus hook dispatcher, written by scripts/enable-hooks.ts.";

/** The dispatcher for one hook: it runs the tracked hook of the worktree that Git starts it in. */
export function dispatcher(hook: string): string {
	return [
		"#!/bin/sh",
		DISPATCHER_MARK,
		"# Git starts a hook in the root of the worktree it runs in. A branch without this hook runs none.",
		`hook="$PWD/${HOOKS_DIR}/${hook}"`,
		'[ -f "$hook" ] || exit 0',
		'exec sh "$hook" "$@"',
		"",
	].join("\n");
}

const SIGNING_WARNING = `
warning: commits pushed to a branch in this repository must be signed, and this checkout is not
configured to sign. Sign with the SSH key you already push with:

  git config --global gpg.format ssh
  git config --global user.signingkey ~/.ssh/id_ed25519.pub
  git config --global commit.gpgsign true

Then register that public key on GitHub as a signing key — Settings > SSH and GPG keys > New SSH
key, key type "Signing Key", or: gh ssh-key add ~/.ssh/id_ed25519.pub --type signing

CONTRIBUTING.md, under "Signed Commits", has the rest.
`;

function git(...args: string[]): string {
	try {
		return execFileSync("git", args, {
			encoding: "utf8",
			stdio: ["ignore", "pipe", "ignore"],
			maxBuffer: CAPTURE_LIMIT_BYTES,
		}).trim();
	} catch {
		return "";
	}
}

/**
 * Whether `core.hooksPath` names this repository's hooks: the tracked directory or the dispatcher
 * that an install generates, relative, in one of `checkouts`, or in a checkout that no longer exists.
 * An absolute one runs one checkout's hooks and `vp` in every worktree, and a dispatcher exists only
 * after an install. A contributor's own hooks directory, even another project's `.vite-hooks`, is
 * neither.
 */
export function namesRepositoryHooks(configured: string, checkouts: readonly string[]): boolean {
	// The rule is the same on every host, whichever platform wrote the path.
	const match = /^(?:(?<checkout>.+)[\\/])?\.vite-hooks(?:[\\/]_)?[\\/]?$/u.exec(configured);
	if (match === null) {
		return false;
	}
	const checkout = match.groups?.checkout;
	if (checkout === undefined) {
		return true;
	}
	if (!path.isAbsolute(checkout) && !path.win32.isAbsolute(checkout)) {
		return false;
	}
	return (
		!existsSync(checkout) ||
		// The native form also expands Windows short names, which `git worktree list` never prints.
		checkouts.some(
			(tree) => existsSync(tree) && realpathSync.native(tree) === realpathSync.native(checkout),
		)
	);
}

/** The paths of the worktrees of this clone that still exist. */
function worktrees(): string[] {
	return git("worktree", "list", "--porcelain")
		.split("\n")
		.flatMap((line) => (line.startsWith("worktree ") ? [line.slice("worktree ".length)] : []))
		.filter((tree) => existsSync(tree));
}

/** The shape of a Git hook's name, such as `pre-push` or `commit-msg`. */
const HOOK_NAME = /^[a-z]+(?:-[a-z]+)*$/u;

/** The hooks of this worktree's branch: each tracked file in the hooks directory but the shared launcher. */
function trackedHooks(worktree: string): string[] {
	const directory = path.join(worktree, HOOKS_DIR);
	if (!existsSync(directory)) {
		return [];
	}
	return readdirSync(directory).filter(
		(name) =>
			HOOK_NAME.test(name) && name !== "run" && statSync(path.join(directory, name)).isFile(),
	);
}

/** The hooks directory that Git uses in this worktree: a configured one, or the clone's common one. */
export function effectiveHooksPath(
	configured: string,
	worktree: string,
	commonHooks: string,
): string {
	if (configured === "") {
		return commonHooks;
	}
	return path.isAbsolute(configured) ? configured : path.join(worktree, configured);
}

/** The clone's common hooks directory, which every worktree uses when `core.hooksPath` is unset. */
function commonHooksDirectory(): string {
	const common = git("rev-parse", "--path-format=absolute", "--git-common-dir");
	return common === "" ? "" : path.join(common, "hooks");
}

/** The directory entry itself, a dangling link among them, or undefined when there is none. */
function entry(file: string): Stats | undefined {
	try {
		return lstatSync(file);
	} catch {
		return undefined;
	}
}

/** Only a regular file that carries the mark is ours; a contributor's link stays theirs, even one that dangles. */
function isDispatcher(file: string): boolean {
	return entry(file)?.isFile() === true && readFileSync(file, "utf8").includes(DISPATCHER_MARK);
}

/**
 * Writes a dispatcher whole: a complete copy is renamed over the old file, so an interrupted install never leaves a
 * truncated one, and an identical file stays untouched.
 */
function writeDispatcher(file: string, content: string): void {
	if (isDispatcher(file) && readFileSync(file, "utf8") === content) {
		return;
	}
	// A dot name, so a copy that an interrupted install leaves behind is never taken for a hook.
	const copy = path.join(path.dirname(file), `.${path.basename(file)}.${process.pid}.tmp`);
	writeFileSync(copy, content, { mode: 0o755 });
	chmodSync(copy, 0o755);
	renameSync(copy, file);
}

/** Each `core.hooksPath` set outside this clone's own configuration, as `<scope> <value>`. */
function otherScopeHooksPaths(): string[] {
	return git("config", "--show-scope", "--get-all", "core.hooksPath")
		.split("\n")
		.flatMap((line) => {
			const tab = line.indexOf("\t");
			const scope = line.slice(0, tab);
			return tab === -1 || scope === "local" || scope === "worktree"
				? []
				: [`${scope} ${line.slice(tab + 1)}`];
		});
}

/**
 * The hook files in the common hooks directory that are not this repository's dispatchers: a contributor's own, or
 * another tool's. Git runs them in every worktree once no `core.hooksPath` is set.
 */
export function foreignHooks(commonHooks: string): string[] {
	if (!existsSync(commonHooks)) {
		return [];
	}
	return (
		readdirSync(commonHooks)
			// Git runs only a file named exactly like a hook, so a sample or a renamed one (`pre-commit.disabled`) runs nothing.
			.filter((name) => HOOK_NAME.test(name))
			.map((name) => path.join(commonHooks, name))
			.filter((file) => {
				const found = entry(file);
				return (
					(found?.isFile() === true || found?.isSymbolicLink() === true) && !isDispatcher(file)
				);
			})
	);
}

/**
 * A warning when Git would run no repository hook in this worktree. A contributor's own hooks directory is theirs; the
 * warning names only one that does not exist. Without one, Git runs the dispatchers that an install writes.
 */
export function missingHooksWarning(): string | undefined {
	const worktree = git("rev-parse", "--show-toplevel");
	const commonHooks = commonHooksDirectory();
	if (worktree === "" || commonHooks === "") {
		return undefined;
	}
	const configured = git("config", "--type=path", "--get", "core.hooksPath");
	const hooks = effectiveHooksPath(configured, worktree, commonHooks);
	if (configured !== "") {
		return existsSync(hooks)
			? undefined
			: `\nwarning: Git runs no repository hook in this worktree: core.hooksPath resolves to ${hooks}, which does not exist.\nRemove the override with \`git config --unset core.hooksPath\` (or \`--worktree\`), and run \`pnpm install --frozen-lockfile\`.\n\n`;
	}
	const tracked = trackedHooks(worktree).map((hook) => path.join(commonHooks, hook));
	const own = tracked.filter((file) => entry(file) !== undefined && !isDispatcher(file));
	if (own.length > 0) {
		return `\nwarning: Git runs your own ${own.join(", ")} in this worktree instead of this repository's hook.\nCall the tracked hook from it, \`sh ./${HOOKS_DIR}/<hook> "$@"\`, or remove it and run \`pnpm install --frozen-lockfile\` again.\n\n`;
	}
	if (tracked.every((file) => isDispatcher(file))) {
		return undefined;
	}
	return `\nwarning: Git runs no repository hook in this worktree: ${commonHooks} has no hook dispatcher.\nRun \`pnpm install --frozen-lockfile\`, which writes them.\n\n`;
}

// An image build or a source tarball has no work tree, and no hooks to enable.
if (import.meta.main && git("rev-parse", "--is-inside-work-tree") === "true") {
	const trees = worktrees();
	const commonHooks = commonHooksDirectory();
	// The dispatchers come first, so no worktree is left without hooks if the install stops before the switch.
	for (const hook of trackedHooks(git("rev-parse", "--show-toplevel"))) {
		const file = path.join(commonHooks, hook);
		// A contributor's own file or link stays; the warning below names it.
		if (entry(file) !== undefined && !isDispatcher(file)) {
			continue;
		}
		mkdirSync(commonHooks, { recursive: true });
		writeDispatcher(file, dispatcher(hook));
	}
	// This repository's hooks named by the shared setting, relative or in one checkout, give way to the dispatchers.
	// A contributor's own hooks directory, local or global, stays, and Git then runs it instead.
	const shared = git("config", "--local", "--get", "core.hooksPath");
	if (namesRepositoryHooks(shared, trees)) {
		// While our hooks path is set, Git ignores the files in the common hooks directory and a hooks path from another
		// scope. Unsetting it would start a stale tool's hook in every worktree, or hand the hooks to that other path,
		// so the switch waits and the relative path stays.
		const held = [
			...foreignHooks(commonHooks).map((file) => `${file} would start running in every worktree`),
			...otherScopeHooksPaths().map((setting) => `core.hooksPath in ${setting} would take over`),
		];
		if (held.length === 0) {
			git("config", "--local", "--unset-all", "core.hooksPath");
		} else {
			if (shared !== HOOKS_DIR) {
				git("config", "--local", "core.hooksPath", HOOKS_DIR);
			}
			process.stderr.write(
				`\nwarning: kept core.hooksPath at ${HOOKS_DIR}, because once it is unset:\n${held.map((reason) => `  ${reason}`).join("\n")}\nRemove or rename each hook file you no longer use and each other hooks path that names this repository's hooks, then run \`pnpm install --frozen-lockfile\` again.\n\n`,
			);
		}
	}
	// A per-worktree override outranks the shared path; drop every one that names this repository's
	// hooks, so no worktree depends on which checkout last ran an install.
	for (const tree of trees) {
		const file = git(
			"-C",
			tree,
			"rev-parse",
			"--path-format=absolute",
			"--git-path",
			"config.worktree",
		);
		if (
			file !== "" &&
			existsSync(file) &&
			namesRepositoryHooks(git("config", "--file", file, "--get", "core.hooksPath"), trees)
		) {
			git("config", "--file", file, "--unset", "core.hooksPath");
		}
	}
	const warning = missingHooksWarning();
	if (warning !== undefined) {
		process.stderr.write(warning);
	}

	// Signing remains a warning so a checkout without a key can still build.
	if (process.env.CI !== "true") {
		const signs =
			git("config", "--get", "--type=bool", "commit.gpgsign") === "true" &&
			git("config", "--get", "user.signingkey") !== "";
		if (!signs) {
			process.stderr.write(SIGNING_WARNING);
		}
	}
}
