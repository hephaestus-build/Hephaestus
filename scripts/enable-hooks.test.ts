import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import { createHash } from "node:crypto";
import {
	cpSync,
	existsSync,
	lstatSync,
	mkdirSync,
	mkdtempSync,
	readFileSync,
	renameSync,
	rmSync,
	statSync,
	symlinkSync,
	writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { after, test } from "node:test";
import { pathToFileURL } from "node:url";

import { DISPATCHER_MARK, namesRepositoryHooks } from "./enable-hooks.ts";
import { environmentForGitFixture } from "./lib/git-environment.ts";
import { CAPTURE_LIMIT_BYTES } from "./lib/process.ts";

const REPO_ROOT = path.resolve(import.meta.dirname, "..");
const SCRIPT = path.join(REPO_ROOT, "scripts", "enable-hooks.ts");
const temporaries: string[] = [];

function globalConfig(contents: string): string {
	const directory = mkdtempSync(path.join(tmpdir(), "enable-hooks-config-"));
	temporaries.push(directory);
	const file = path.join(directory, "gitconfig");
	writeFileSync(file, contents);
	return file;
}

// The install reads CI to decide whether to advise on signing; each test states its own answer.
function hookFreeEnv(overrides: NodeJS.ProcessEnv = {}): NodeJS.ProcessEnv {
	return environmentForGitFixture({ CI: undefined, ...overrides });
}

after(() => {
	for (const temporary of temporaries) {
		rmSync(temporary, { recursive: true, force: true });
	}
});

function clone(): { repository: string; git: (...args: string[]) => string } {
	const repository = mkdtempSync(path.join(tmpdir(), "enable-hooks-"));
	temporaries.push(repository);
	const git = (...args: string[]): string =>
		execFileSync("git", args, {
			cwd: repository,
			encoding: "utf8",
			maxBuffer: CAPTURE_LIMIT_BYTES,
			env: hookFreeEnv(),
		}).trim();
	git("init", "--quiet");
	cpSync(path.join(REPO_ROOT, ".vite-hooks"), path.join(repository, ".vite-hooks"), {
		recursive: true,
	});
	// The pre-push hook first checks the install against the lockfile.
	mkdirSync(path.join(repository, "scripts"));
	cpSync(
		path.join(REPO_ROOT, "scripts", "check-install.ts"),
		path.join(repository, "scripts", "check-install.ts"),
	);
	writeFileSync(path.join(repository, "pnpm-lock.yaml"), "lockfileVersion: '9.0'\n");
	return { repository, git };
}

/**
 * A worktree's install: its `vp`, a script with `body`, and the workspace state with which pnpm records
 * that it installed from the worktree's lockfile.
 */
function fakeInstall(tree: string, body: string): void {
	const bin = path.join(tree, "node_modules", ".bin");
	mkdirSync(bin, { recursive: true });
	writeFileSync(path.join(bin, "vp"), `#!/bin/sh\n${body}\n`, { mode: 0o755 });
	const lockfile = readFileSync(path.join(tree, "pnpm-lock.yaml"));
	writeFileSync(
		path.join(tree, "node_modules", ".pnpm-workspace-state-v1.json"),
		JSON.stringify({
			validation: { lockfile: createHash("sha256").update(lockfile).digest("hex").slice(0, 32) },
		}),
	);
}

/** The shared `core.hooksPath`, or "" when it is unset. */
function hooksPath(repository: string): string {
	return spawnSync("git", ["config", "--local", "--get", "core.hooksPath"], {
		cwd: repository,
		encoding: "utf8",
		env: hookFreeEnv(),
	}).stdout.trim();
}

/** The clone's common hooks directory, where the install writes its dispatchers. */
function commonHooks(repository: string): string {
	return path.join(
		execFileSync("git", ["rev-parse", "--path-format=absolute", "--git-common-dir"], {
			cwd: repository,
			encoding: "utf8",
			env: hookFreeEnv(),
		}).trim(),
		"hooks",
	);
}

function assertDispatchers(repository: string) {
	for (const hook of ["commit-msg", "pre-push"]) {
		assert.match(
			readFileSync(path.join(commonHooks(repository), hook), "utf8"),
			new RegExp(DISPATCHER_MARK, "u"),
		);
	}
}

function install(directory: string, env: NodeJS.ProcessEnv = hookFreeEnv()) {
	const result = spawnSync("node", [SCRIPT], {
		cwd: directory,
		encoding: "utf8",
		maxBuffer: CAPTURE_LIMIT_BYTES,
		env,
	});
	assert.equal(result.status, 0, `${result.stdout}${result.stderr}`);
	return result;
}

/**
 * A push to a local bare repository under a GitHub URL: the pre-push hook runs its checks only for GitHub, and
 * insteadOf sends the push to the local repository.
 */
const pushAsGitHub = (remote: string, refspec: string, ...options: string[]) => [
	"-c",
	`url.${remote.replaceAll("\\", "/")}.insteadOf=https://github.com/hephaestus-build/hook-probe`,
	"push",
	...options,
	"https://github.com/hephaestus-build/hook-probe",
	refspec,
];

void test("an install writes a dispatcher for each tracked hook, sets no hooks path, and is idempotent", () => {
	const { repository } = clone();
	install(repository);
	assertDispatchers(repository);
	assert.equal(hooksPath(repository), "");
	const prePush = path.join(commonHooks(repository), "pre-push");
	const first = statSync(prePush).ino;
	install(repository);
	// An identical dispatcher stays the same file: the install writes only a changed one, by renaming a whole copy.
	assert.equal(statSync(prePush).ino, first);
	assert.equal(hooksPath(repository), "");
	// The launcher is not a hook.
	assert.ok(!existsSync(path.join(commonHooks(repository), "run")));
});

void test("an install removes a hooks path that names this repository's hooks, relative or in one checkout", () => {
	for (const configured of [
		// What every install set until the dispatchers.
		() => ".vite-hooks",
		() => ".vite-hooks/_",
		() => "/elsewhere/main-checkout/.vite-hooks/_",
		// What Claude Code's agent worktrees write over the relative value: this clone's checkout, by an absolute path.
		(repository: string) => path.join(repository, ".vite-hooks"),
		() => "/elsewhere/t3-d5d75adf/.vite-hooks",
	]) {
		const { repository, git } = clone();
		git("config", "core.hooksPath", configured(repository));
		install(repository);
		assert.equal(hooksPath(repository), "", configured(repository));
		assertDispatchers(repository);
	}
});

void test("an install leaves a contributor's custom hooks directory intact", () => {
	const { repository, git } = clone();
	git("config", "core.hooksPath", ".custom-hooks");
	install(repository);
	assert.equal(git("config", "core.hooksPath"), ".custom-hooks");
});

void test("an install keeps a contributor's own hook file and says so", () => {
	const { repository } = clone();
	const own = path.join(commonHooks(repository), "pre-push");
	mkdirSync(path.dirname(own), { recursive: true });
	writeFileSync(own, "#!/bin/sh\necho mine\n", { mode: 0o755 });
	const result = install(repository);
	assert.equal(readFileSync(own, "utf8"), "#!/bin/sh\necho mine\n");
	assert.match(result.stderr, /Git runs your own .*pre-push/u);
	assert.match(
		readFileSync(path.join(commonHooks(repository), "commit-msg"), "utf8"),
		new RegExp(DISPATCHER_MARK, "u"),
	);
});

void test("an install holds the switch while another tool's hook would start running in every worktree", () => {
	const { repository, git } = clone();
	git("add", "--all");
	git("config", "user.name", "Hooks Test");
	git("config", "user.email", "test@example.invalid");
	git("-c", "commit.gpgsign=false", "commit", "--quiet", "--message", "hooks");
	// A stale tool's hook, which Git ignores while our hooks path is set: one that fails every commit.
	const stale = path.join(commonHooks(repository), "pre-commit");
	mkdirSync(path.dirname(stale), { recursive: true });
	writeFileSync(stale, "#!/bin/sh\necho stale >&2\nexit 1\n", { mode: 0o755 });
	const commit = () =>
		spawnSync(
			"git",
			[
				"-c",
				"commit.gpgsign=false",
				"commit",
				"--quiet",
				"--allow-empty",
				"--no-verify",
				"-m",
				"x",
			],
			{
				cwd: repository,
				encoding: "utf8",
				env: hookFreeEnv(),
			},
		);
	for (const configured of [".vite-hooks", path.join(repository, ".vite-hooks")]) {
		git("config", "core.hooksPath", configured);
		const result = install(repository);
		assert.equal(hooksPath(repository), ".vite-hooks", configured);
		assert.match(
			result.stderr,
			/kept core\.hooksPath at \.vite-hooks, because once it is unset:\n.*pre-commit would start running in every worktree/u,
		);
		assert.equal(readFileSync(stale, "utf8"), "#!/bin/sh\necho stale >&2\nexit 1\n");
	}
	// The stale hook still does not run.
	const held = spawnSync(
		"git",
		["-c", "commit.gpgsign=false", "commit", "--quiet", "--allow-empty", "-m", "chore: held"],
		{
			cwd: repository,
			encoding: "utf8",
			env: hookFreeEnv({ VP_GIT_HOOKS: "0" }),
		},
	);
	assert.equal(held.status, 0, held.stderr);
	assert.doesNotMatch(held.stderr, /stale/u);
	assert.equal(commit().status, 0);

	// Once the contributor renames it away from a hook's name, Git no longer runs it, and the next install switches.
	renameSync(stale, `${stale}.disabled`);
	install(repository);
	assert.equal(hooksPath(repository), "");
	assertDispatchers(repository);
});

void test("an install holds the switch while a hooks path in another scope would take over", () => {
	for (const global of [".vite-hooks/_", "/Users/someone/.githooks"]) {
		const { repository, git } = clone();
		git("config", "core.hooksPath", ".vite-hooks");
		const env = hookFreeEnv({
			GIT_CONFIG_GLOBAL: globalConfig(`[core]\n\thooksPath = ${global}\n`),
		});
		const result = install(repository, env);
		assert.equal(hooksPath(repository), ".vite-hooks", global);
		assert.match(
			result.stderr,
			new RegExp(
				`core\\.hooksPath in global ${global.replaceAll(".", String.raw`\.`)} would take over`,
				"u",
			),
		);
		assertDispatchers(repository);
	}
});

void test("an install keeps a contributor's hook link, even one whose target is missing", () => {
	const { repository } = clone();
	const link = path.join(commonHooks(repository), "commit-msg");
	const target = path.join(repository, "missing", "commit-msg");
	mkdirSync(path.dirname(link), { recursive: true });
	symlinkSync(target, link);
	const result = install(repository);
	assert.ok(lstatSync(link).isSymbolicLink());
	assert.ok(!existsSync(target), "the install wrote nothing through the link");
	assert.match(result.stderr, /Git runs your own .*commit-msg/u);
	assert.match(
		readFileSync(path.join(commonHooks(repository), "pre-push"), "utf8"),
		new RegExp(DISPATCHER_MARK, "u"),
	);
});

void test("an install keeps a contributor's global hooks directory", () => {
	const { repository, git } = clone();
	const custom = mkdtempSync(path.join(tmpdir(), "enable-hooks-global-"));
	temporaries.push(custom);
	const env = hookFreeEnv({ GIT_CONFIG_GLOBAL: globalConfig(`[core]\n\thooksPath = ${custom}\n`) });
	const result = install(repository, env);
	assert.ok(!git("config", "--local", "--list").includes("core.hookspath="));
	assert.doesNotMatch(result.stderr, /Git runs no repository hook/u);
});

void test("disabled hooks stay disabled: the launcher runs nothing", () => {
	const { repository, git } = clone();
	git("config", "vp.hooks.disabled", "true");
	install(repository);
	const run = (env: NodeJS.ProcessEnv) =>
		// Git starts hooks through sh, also on Windows, where the file itself is not executable.
		spawnSync("sh", [path.join(repository, ".vite-hooks", "run"), "pre-push", "false"], {
			cwd: repository,
			encoding: "utf8",
			env,
		});
	assert.equal(run(hookFreeEnv()).status, 0);
	git("config", "--unset", "vp.hooks.disabled");
	assert.equal(run(hookFreeEnv({ VP_GIT_HOOKS: "0" })).status, 0);
	// Enabled again, with no install in this fixture: the hook refuses rather than skips.
	assert.equal(run(hookFreeEnv()).status, 1);
});

void test("a fresh worktree runs the repository's hooks without an install, and refuses loudly until it has one", () => {
	const { repository, git } = clone();
	git("add", "--all");
	git("config", "user.name", "Hooks Test");
	git("config", "user.email", "test@example.invalid");
	git("-c", "commit.gpgsign=false", "commit", "--quiet", "--message", "hooks");
	// What every clone had: the shared path names the dispatcher that only an install creates.
	git("config", "core.hooksPath", ".vite-hooks/_");
	const remote = mkdtempSync(path.join(tmpdir(), "enable-hooks-remote-"));
	temporaries.push(remote);
	execFileSync("git", ["init", "--quiet", "--bare", remote], { env: hookFreeEnv() });
	const worktree = path.join(mkdtempSync(path.join(tmpdir(), "enable-hooks-worktree-")), "fresh");
	temporaries.push(path.dirname(worktree));
	git("worktree", "add", "--quiet", "-b", "fresh", worktree);
	// No install in the new worktree: no dispatcher, no node_modules.
	assert.ok(!existsSync(path.join(worktree, "node_modules")));
	// Each push names a new branch, so it always sends a ref that the remote does not have yet.
	let pushes = 0;
	const push = () =>
		spawnSync("git", pushAsGitHub(remote, `HEAD:refs/heads/fresh-${(pushes += 1)}`), {
			cwd: worktree,
			encoding: "utf8",
			env: hookFreeEnv(),
		});
	const silent = push();
	assert.equal(silent.status, 0, "before: the push passes with no hook at all");
	assert.doesNotMatch(silent.stderr, /pre-push/u);

	install(repository);
	const refused = push();
	assert.notEqual(refused.status, 0, "a push without an install must not pass its hooks");
	assert.match(refused.stderr, /has no install, so its pre-push checks cannot run/u);

	// Once the worktree has its own `vp`, the hook runs it.
	const calls = path.join(worktree, "calls");
	fakeInstall(worktree, `echo "$*" >> "${calls}"`);
	const pushed = push();
	assert.equal(pushed.status, 0, pushed.stderr);
	assert.equal(readFileSync(calls, "utf8").trim(), "run check:push");
});

void test("a push runs the checks only when it sends a commit the remote does not have at that ref", () => {
	const { repository, git } = clone();
	git("add", "--all");
	git("config", "user.name", "Hooks Test");
	git("config", "user.email", "test@example.invalid");
	git("-c", "commit.gpgsign=false", "commit", "--quiet", "--message", "hooks");
	install(repository);
	const calls = path.join(repository, "calls");
	writeFileSync(calls, "");
	fakeInstall(repository, `echo "$*" >> "${calls}"`);
	const remote = mkdtempSync(path.join(tmpdir(), "enable-hooks-remote-"));
	temporaries.push(remote);
	execFileSync("git", ["init", "--quiet", "--bare", remote], { env: hookFreeEnv() });
	const push = (refspec: string) => {
		const result = spawnSync("git", pushAsGitHub(remote, refspec), {
			cwd: repository,
			encoding: "utf8",
			env: hookFreeEnv(),
		});
		assert.equal(result.status, 0, result.stderr);
		return result.stderr;
	};
	// The commit-msg hook calls `vp` too, so count only the push checks.
	const pushChecks = () =>
		readFileSync(calls, "utf8")
			.split("\n")
			.filter((line) => line.startsWith("run check:push"));
	const checks = () => pushChecks().length;

	push("HEAD:refs/heads/probe");
	assert.equal(checks(), 1, "a new commit is checked");
	assert.equal(pushChecks().at(-1), "run check:push", "a new branch compares with main");
	const remoteHead = git("rev-parse", "HEAD").trim();

	// Pushed again, as a second tool does after a gated push: Git sends no ref line at all.
	assert.match(push("HEAD:refs/heads/probe"), /remote already has what this push sends/u);
	assert.equal(checks(), 1, "the same commit again is not checked");

	// The same commit under a new name is a ref the remote does not have.
	push("HEAD:refs/heads/probe-copy");
	assert.equal(checks(), 2);

	assert.match(push(":refs/heads/probe-copy"), /remote already has what this push sends/u);
	assert.equal(checks(), 2, "deleting a ref sends nothing to check");

	git("-c", "commit.gpgsign=false", "commit", "--quiet", "--allow-empty", "--message", "next");
	push("HEAD:refs/heads/probe");
	assert.equal(checks(), 3, "a new commit on the ref is checked");
	assert.equal(
		pushChecks().at(-1),
		`run check:push --since ${remoteHead}`,
		"a branch that the remote has is checked from the remote's head",
	);
});

void test("through the dispatcher, a push skips the checks with --no-verify and for a remote that is not GitHub", () => {
	const { repository, git } = clone();
	git("add", "--all");
	git("config", "user.name", "Hooks Test");
	git("config", "user.email", "test@example.invalid");
	git("-c", "commit.gpgsign=false", "commit", "--quiet", "--message", "hooks");
	install(repository);
	const calls = path.join(repository, "calls");
	writeFileSync(calls, "");
	fakeInstall(repository, `echo "$*" >> "${calls}"`);
	const remote = mkdtempSync(path.join(tmpdir(), "enable-hooks-remote-"));
	temporaries.push(remote);
	execFileSync("git", ["init", "--quiet", "--bare", remote], { env: hookFreeEnv() });
	const push = (args: string[]) =>
		spawnSync("git", args, { cwd: repository, encoding: "utf8", env: hookFreeEnv() });

	const local = push(["push", remote, "HEAD:refs/heads/local"]);
	assert.equal(local.status, 0, local.stderr);
	assert.match(local.stderr, /is not a GitHub remote, so the push checks do not run/u);

	const skipped = push(pushAsGitHub(remote, "HEAD:refs/heads/skipped", "--no-verify"));
	assert.equal(skipped.status, 0, skipped.stderr);
	assert.equal(readFileSync(calls, "utf8"), "", "neither push ran the checks");

	const checked = push(pushAsGitHub(remote, "HEAD:refs/heads/checked"));
	assert.equal(checked.status, 0, checked.stderr);
	assert.equal(readFileSync(calls, "utf8").trim(), "run check:push");
});

void test("an install from an older lockfile stops the push in one line before vp starts", () => {
	const { repository, git } = clone();
	git("add", "--all");
	git("config", "user.name", "Hooks Test");
	git("config", "user.email", "test@example.invalid");
	git("-c", "commit.gpgsign=false", "commit", "--quiet", "--message", "hooks");
	install(repository);
	const calls = path.join(repository, "calls");
	writeFileSync(calls, "");
	fakeInstall(repository, `echo "$*" >> "${calls}"`);
	// The lockfile moves on after the install, as a rebase onto a newer main does.
	writeFileSync(path.join(repository, "pnpm-lock.yaml"), "lockfileVersion: '9.0'\nimporters: {}\n");
	const remote = mkdtempSync(path.join(tmpdir(), "enable-hooks-remote-"));
	temporaries.push(remote);
	execFileSync("git", ["init", "--quiet", "--bare", remote], { env: hookFreeEnv() });
	const pushed = spawnSync("git", pushAsGitHub(remote, "HEAD:refs/heads/stale"), {
		cwd: repository,
		encoding: "utf8",
		env: hookFreeEnv(),
	});
	assert.notEqual(pushed.status, 0);
	assert.match(
		pushed.stderr,
		/^node_modules is older than pnpm-lock\.yaml: run pnpm install --frozen-lockfile\n/mu,
	);
	assert.equal(readFileSync(calls, "utf8"), "", "vp did not start");
});

void test("a worktree whose branch has no tracked hook runs none", () => {
	const { repository, git } = clone();
	git("add", "--all");
	git("config", "user.name", "Hooks Test");
	git("config", "user.email", "test@example.invalid");
	git("-c", "commit.gpgsign=false", "commit", "--quiet", "--message", "hooks");
	install(repository);
	// A branch from before the tracked hooks.
	git("rm", "--quiet", "-r", ".vite-hooks");
	git("-c", "commit.gpgsign=false", "commit", "--quiet", "--message", "no hooks");
	const remote = mkdtempSync(path.join(tmpdir(), "enable-hooks-remote-"));
	temporaries.push(remote);
	execFileSync("git", ["init", "--quiet", "--bare", remote], { env: hookFreeEnv() });
	const pushed = spawnSync("git", pushAsGitHub(remote, "HEAD:refs/heads/old"), {
		cwd: repository,
		encoding: "utf8",
		env: hookFreeEnv(),
	});
	assert.equal(pushed.status, 0, pushed.stderr);
	assert.doesNotMatch(pushed.stderr, /pre-push|has no install/u);
});

void test("each worktree runs its own hooks, whichever worktree last ran an install", () => {
	const { git } = clone();
	git("add", "--all");
	git("config", "user.name", "Hooks Test");
	git("config", "user.email", "test@example.invalid");
	git("-c", "commit.gpgsign=false", "commit", "--quiet", "--message", "hooks");
	const parent = mkdtempSync(path.join(tmpdir(), "enable-hooks-worktrees-"));
	temporaries.push(parent);
	const calls = path.join(parent, "calls");
	const add = (name: string) => {
		const tree = path.join(parent, name);
		git("worktree", "add", "--quiet", "-b", name, tree);
		// Each worktree's own install: a `vp` that says which worktree it belongs to.
		fakeInstall(tree, `echo ${name} >> "${calls}"`);
		return tree;
	};
	const first = add("first");
	const second = add("second");
	// What the clone had: the shared path names one worktree's hooks, and a per-worktree override
	// names another worktree's dispatcher, which does not exist.
	git("config", "core.hooksPath", path.join(first, ".vite-hooks"));
	git("config", "extensions.worktreeConfig", "true");
	execFileSync(
		"git",
		["config", "--worktree", "core.hooksPath", path.join(first, ".vite-hooks", "_")],
		{
			cwd: second,
			env: hookFreeEnv(),
		},
	);

	install(second);
	const fresh = add("fresh");
	const remote = mkdtempSync(path.join(tmpdir(), "enable-hooks-remote-"));
	temporaries.push(remote);
	execFileSync("git", ["init", "--quiet", "--bare", remote], { env: hookFreeEnv() });
	for (const tree of [first, second, fresh]) {
		const pushed = spawnSync(
			"git",
			pushAsGitHub(remote, `HEAD:refs/heads/${path.basename(tree)}`),
			{
				cwd: tree,
				encoding: "utf8",
				env: hookFreeEnv(),
			},
		);
		assert.equal(pushed.status, 0, pushed.stderr);
	}
	assert.deepEqual(readFileSync(calls, "utf8").trim().split("\n"), ["first", "second", "fresh"]);
	assert.equal(hooksPath(first), "");

	// A tool rewrites the shared value to one checkout's hooks after the install: the dispatchers no longer run, and
	// every worktree would push with the first one's `vp`. The next install in any worktree removes it.
	git("config", "core.hooksPath", path.join(first, ".vite-hooks"));
	install(fresh);
	assert.equal(hooksPath(first), "");
});

void test("an install warns when this worktree's own hooks path has no hooks", () => {
	const { repository, git } = clone();
	git("config", "extensions.worktreeConfig", "true");
	git("config", "--worktree", "core.hooksPath", path.join(repository, "no-such-hooks"));
	assert.match(install(repository).stderr, /Git runs no repository hook in this worktree/u);
	// An override that names a dispatcher is this repository's own, so the install drops it.
	git("config", "--worktree", "core.hooksPath", path.join(repository, ".vite-hooks", "_"));
	assert.doesNotMatch(install(repository).stderr, /Git runs no repository hook/u);
	assert.equal(hooksPath(repository), "");
	assertDispatchers(repository);
});

void test("check:affected warns in a clone whose hooks path is unset or missing", () => {
	const { repository, git } = clone();
	const warning = () =>
		execFileSync(
			"node",
			[
				"--input-type=module",
				"--eval",
				`import { missingHooksWarning } from ${JSON.stringify(pathToFileURL(SCRIPT).href)}; process.stdout.write(missingHooksWarning() ?? "");`,
			],
			{ cwd: repository, encoding: "utf8", env: hookFreeEnv() },
		);
	assert.match(warning(), /has no hook dispatcher\.\nRun `pnpm install/u);
	git("config", "core.hooksPath", ".vite-hooks/_");
	assert.match(warning(), /resolves to .*\.vite-hooks[\\/]_, which does not exist/u);
	install(repository);
	assert.equal(warning(), "");
});

void test("only this repository's hooks count as such: relative, in a worktree, or in a removed checkout", () => {
	const checkout = mkdtempSync(path.join(tmpdir(), "enable-hooks-checkout-"));
	temporaries.push(checkout);
	const other = mkdtempSync(path.join(tmpdir(), "enable-hooks-other-project-"));
	temporaries.push(other);
	assert.ok(namesRepositoryHooks(".vite-hooks/_", []));
	assert.ok(namesRepositoryHooks(".vite-hooks", []));
	assert.ok(namesRepositoryHooks(path.join(checkout, ".vite-hooks"), [checkout]));
	assert.ok(namesRepositoryHooks(`${path.join(checkout, ".vite-hooks", "_")}/`, [checkout]));
	assert.ok(namesRepositoryHooks("/Users/someone/removed/t3-d5d75adf/.vite-hooks", []));
	assert.ok(namesRepositoryHooks(String.raw`C:\work\Hephaestus\.vite-hooks\_`, []));
	// Another project's hooks directory that happens to share the name stays the contributor's.
	assert.ok(!namesRepositoryHooks(path.join(other, ".vite-hooks"), [checkout]));
	assert.ok(!namesRepositoryHooks("tools/.vite-hooks", []));
	assert.ok(!namesRepositoryHooks("/Users/someone/.custom-hooks", []));
	assert.ok(!namesRepositoryHooks("/Users/someone/.vite-hooks-mine", []));
	assert.ok(!namesRepositoryHooks("", []));
});
void test("a source archive installs without Git configuration or signing advice", () => {
	const directory = mkdtempSync(path.join(tmpdir(), "enable-hooks-archive-"));
	temporaries.push(directory);
	const result = spawnSync("node", [SCRIPT], {
		cwd: directory,
		encoding: "utf8",
		env: hookFreeEnv(),
	});
	assert.equal(result.status, 0, `${result.stdout}${result.stderr}`);
	assert.equal(result.stderr, "");
});

void test("an install without commit signing configured warns and still succeeds", () => {
	const { repository } = clone();
	const result = spawnSync("node", [SCRIPT], {
		cwd: repository,
		encoding: "utf8",
		maxBuffer: CAPTURE_LIMIT_BYTES,
		env: hookFreeEnv(),
	});
	assert.equal(result.status, 0, `${result.stdout}${result.stderr}`);
	assert.match(result.stderr, /git config --global commit\.gpgsign true/u);
	assert.match(result.stderr, /gh ssh-key add .* --type signing/u);
});

void test("an install with commit signing configured says nothing about it", () => {
	const { repository } = clone();
	const signing = globalConfig(
		"[gpg]\n\tformat = ssh\n[user]\n\tsigningkey = ~/.ssh/id_ed25519.pub\n[commit]\n\tgpgsign = true\n",
	);
	const result = spawnSync("node", [SCRIPT], {
		cwd: repository,
		encoding: "utf8",
		maxBuffer: CAPTURE_LIMIT_BYTES,
		env: hookFreeEnv({ GIT_CONFIG_GLOBAL: signing }),
	});
	assert.equal(result.status, 0, `${result.stdout}${result.stderr}`);
	assert.doesNotMatch(result.stderr, /commit\.gpgsign/u);
});

void test("an install on a runner stays silent even with no commit signing configured", () => {
	const { repository } = clone();
	const result = spawnSync("node", [SCRIPT], {
		cwd: repository,
		encoding: "utf8",
		maxBuffer: CAPTURE_LIMIT_BYTES,
		env: hookFreeEnv({ CI: "true" }),
	});
	assert.equal(result.status, 0, `${result.stdout}${result.stderr}`);
	assert.equal(hooksPath(repository), "");
	assertDispatchers(repository);
	assert.doesNotMatch(result.stderr, /commit\.gpgsign/u);
});
