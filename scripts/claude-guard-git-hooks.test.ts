import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { copyFileSync, mkdirSync, mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { after, test } from "node:test";

import { bypassOf, commandOf, denial, shellCommands } from "./claude-guard-git-hooks.ts";
import { asArray, asRecord, asString, readJsonFileSync } from "./lib/json.ts";

const REPO_ROOT = path.resolve(import.meta.dirname, "..");
const GUARD = path.join(import.meta.dirname, "claude-guard-git-hooks.ts");

/*
 * Every command below is an inert string. The guard reads it and nothing runs it.
 */

/** The two commands that skipped the hooks, as an agent wrote them. */
const FAILURE_SHAPES = [
	'git add scripts/example.ts docs/contributor/example.mdx && git -c core.hooksPath= commit -m "fix(scripts): example"',
	'cd /work/repo && git add -A && git -c core.hooksPath=/dev/null commit -q --no-verify -m "fix: example"',
];

const REFUSED: Readonly<Record<string, readonly string[]>> = {
	"uses --no-verify": [
		"git commit --no-verify -m x",
		"git commit --no-verif -m x",
		"git commit -m x --no-verify",
		"git push --no-verify",
		"git push origin HEAD --no-verify",
		"git -C ../other push --no-verify",
		"git merge --no-verify topic",
		"git rebase --no-verify main",
	],
	"uses -n, which skips the commit hooks": [
		"git commit -n -m x",
		"git commit -nm x",
		"git commit -anm x",
		"git commit -m x -n",
		"git commit -q -n",
		"read -r name <<< 'example'\ngit commit -n",
		"git commit -F - <<< 'chore: example' -n",
	],
	"overrides core.hooksPath": [
		...FAILURE_SHAPES,
		"git -c core.hookspath=/dev/null commit -m x",
		"git -c core.hooksPath commit -m x",
		"git -c user.name=x -c core.hooksPath=/x push",
		"git --config-env=core.hooksPath=HOOKS commit -m x",
		"git --config-env core.hooksPath=HOOKS commit -m x",
		"git -c core.hooksPath=/dev/null status",
		"git config core.hooksPath /dev/null",
		'git config --global core.hooksPath ""',
		"git config set core.hooksPath /x",
		"git config --local --add core.hooksPath /x",
		"git config --replace-all core.hooksPath /x",
		"git config --file extra.cfg core.hooksPath /x",
		"GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=core.hooksPath GIT_CONFIG_VALUE_0=/dev/null git commit -m x",
		"env GIT_CONFIG_KEY_0=core.hookspath git commit -m x",
		"export GIT_CONFIG_KEY_1=core.hooksPath; git commit -m x",
		`GIT_CONFIG_PARAMETERS="'core.hookspath'='/dev/null'" git commit -m x`,
	],
	"sets VP_GIT_HOOKS=0, which turns the hooks off": ["VP_GIT_HOOKS=0 git commit -m x"],
	"sets HUSKY=0, which turns the hooks off": ["HUSKY=0 git push"],
	"turns the hooks off with vp.hooks.disabled": [
		"git -c vp.hooks.disabled=true commit -m x",
		"git -c vp.hooks.disabled commit -m x",
		"git -c VP.Hooks.Disabled=yes push",
		"git --config-env=vp.hooks.disabled=FLAG commit -m x",
		"git config vp.hooks.disabled true",
		"git config --bool vp.hooks.disabled yes",
		"git config set vp.hooks.disabled 1",
		"GIT_CONFIG_KEY_0=vp.hooks.disabled git commit -m x",
		`GIT_CONFIG_PARAMETERS="'vp.hooks.disabled'='true'" git commit -m x`,
	],
};

/** Commands that look close to a refused one and must run. */
const ALLOWED = [
	// Ordinary commits, amends and pushes.
	'git commit -m "fix: example"',
	"git commit -am 'fix: example'",
	"git commit --amend --no-edit",
	"git commit --amend -m x",
	"git commit -S -m x",
	"git commit -F message.txt",
	"git push",
	"git push --force-with-lease=branch:abc123 origin abc123:refs/heads/branch",
	"git -c user.name=example commit -m x",
	"git -C '/work/my repo' commit -m x",
	"VP_GIT_HOOKS=1 git commit -m x",
	// A dry run, and `-n` that means something else.
	"git push -n",
	"git push --dry-run origin HEAD",
	"git rebase -n main",
	"git log -n 5",
	"head -n 5 file.txt",
	"echo -n text",
	"grep -n example file.txt",
	// Other configuration, and the recovery that `scripts/enable-hooks.ts` recommends.
	"git config --local pull.rebase true",
	"git config set color.ui auto",
	"git config --file .context/example.cfg --add user.name example",
	"git config --unset core.hooksPath",
	"git config --worktree --unset core.hooksPath",
	"git config --unset-all vp.hooks.disabled",
	"git config vp.hooks.disabled false",
	"git config --unset vp.hooks.disabled",
	"git -c vp.hooks.disabled=false commit -m x",
	// Redirections.
	"cat <<< 'git commit -n'\ngit status",
	"git config core.hooksPath 2>/dev/null",
	"git config --get core.hooksPath 2>/dev/null || echo none",
	"git commit -m x 2>&1",
	"git status > out.txt",
	// Reads of the configuration.
	"git config --get core.hooksPath",
	"git config core.hooksPath",
	"git config --list",
	"git config --local -l",
	String.raw`git config --get-regexp '^vp\.'`,
	"git config get user.name",
	"git config --type=bool vp.hooks.disabled",
	"git config vp.hooks.disabled",
	// Text that names a refused flag without running it.
	'git commit -m "docs: refuse --no-verify and core.hooksPath"',
	"git commit -m 'docs: git -c core.hooksPath= commit is refused'",
	'git commit -m "--no-verify"',
	'git commit -m x -m "GIT_CONFIG_KEY_0=core.hooksPath"',
	'echo "git commit --no-verify"',
	"printf '%s' 'git push --no-verify'",
	"git log --grep='--no-verify'",
	"git commit -m x # --no-verify",
	"git commit -F - <<'EOF'\nfix: example\n\ngit commit --no-verify is refused\ngit -c core.hooksPath= commit is refused\nEOF",
	"git commit -m \"$(cat <<'EOF'\nfix: example\n\ngit push --no-verify is refused\nEOF\n)\"",
	// Ordinary chains.
	"git status && git diff --stat | head -n 20",
	"cd /work/repo && git add -A && git commit -m x && git push",
	"if git diff --quiet; then echo clean; fi",
	"bash -c 'git status'",
	"",
];

for (const [reason, commands] of Object.entries(REFUSED)) {
	for (const command of commands) {
		void test(`refuses ${JSON.stringify(command)}`, () => {
			assert.equal(bypassOf(command), reason);
		});
	}
}

for (const command of ALLOWED) {
	void test(`allows ${JSON.stringify(command)}`, () => {
		assert.equal(bypassOf(command), undefined);
	});
}

void test("refuses a bypass that a shell, a wrapper, a group or a separator hides", () => {
	for (const command of [
		'bash -c "git commit -n -m x"',
		"sh -lc 'git commit --no-verify'",
		'eval "git push --no-verify"',
		"(git commit -n)",
		"echo $(git commit -n)",
		"if true; then git commit -n; fi",
		"time git commit -n",
		"command git commit -n",
		"env -u HOME -C /work git commit -n",
		"/usr/bin/git commit -n",
		'echo "$(git commit -n)"',
		'echo "a $(echo $(git commit --no-verify)) b"',
		'git commit -m "$(git -c core.hooksPath=/x log -1)"',
		'echo "`git commit -n`"',
		"git status\ngit push --no-verify",
		"git commit -F - <<'EOF'\nmessage\nEOF\ngit push --no-verify",
		"git status; git commit -n",
		"git status || git commit -n",
		"git status & git commit -n",
		'"git" commit -n',
		String.raw`\git commit -n`,
	]) {
		assert.notEqual(
			bypassOf(command),
			undefined,
			`expected a refusal for ${JSON.stringify(command)}`,
		);
	}
});

void test("reads shell words and drops quotes, comments and heredoc bodies", () => {
	assert.deepEqual(shellCommands(String.raw`a 'b c' "d \"e\" f" g\ h && i; j | k # l`), [
		["a", "b c", 'd "e" f', "g h"],
		["i"],
		["j"],
		["k"],
	]);
	assert.deepEqual(shellCommands('echo "a $(b c) d" e 2>&1 f >out g'), [
		["b", "c"],
		["echo", "a  d", "e", "f", "g"],
	]);
	assert.deepEqual(shellCommands("cat <<-EOF\n\tbody\n\tEOF\nnext"), [["cat"], ["next"]]);
	assert.deepEqual(shellCommands("echo ''"), [["echo", ""]]);
	assert.deepEqual(shellCommands("echo 'unterminated"), [["echo", "unterminated"]]);
});

const call = (value: unknown): string => JSON.stringify(value);

void test("reads the command of a Bash tool call and nothing else", () => {
	assert.equal(commandOf(call({ tool_name: "Bash", tool_input: { command: "ls" } })), "ls");
	assert.equal(commandOf(call({ tool_input: { command: "ls" } })), "ls");
	assert.equal(commandOf(call({ tool_name: "Edit", tool_input: { command: "ls" } })), undefined);
	assert.equal(commandOf(call({ tool_name: "Bash", tool_input: {} })), undefined);
	assert.equal(commandOf(call({ tool_name: "Bash", tool_input: { command: 1 } })), undefined);
	assert.equal(commandOf(call(null)), undefined);
	assert.equal(commandOf("not json"), undefined);
	assert.equal(commandOf(""), undefined);
});

void test("a denial names the rule and what to do, not the command", () => {
	const message = denial("uses --no-verify");
	assert.match(message, /Do not skip repository Git hooks\./u);
	assert.match(message, /Fix the hook failure/u);
});

/** A copy of the guard with no `node_modules` anywhere above it, in a directory whose name has a space. */
const sandbox = mkdtempSync(path.join(tmpdir(), "guard-"));
const projectDir = path.join(sandbox, "project dir $HOME");
mkdirSync(path.join(projectDir, "scripts"), { recursive: true });
copyFileSync(GUARD, path.join(projectDir, "scripts", "claude-guard-git-hooks.ts"));
after(() => rmSync(sandbox, { force: true, recursive: true }));

/** The command that `.claude/settings.json` registers for Bash, asserting that it registers nothing else. */
function registeredCommand(): string {
	const settings = asRecord(
		readJsonFileSync(path.join(REPO_ROOT, ".claude", "settings.json")),
		".claude/settings.json",
	);
	const events = asRecord(settings.hooks, "hooks");
	assert.deepEqual(Object.keys(events), ["PreToolUse"]);
	const matchers = asArray(events.PreToolUse, "hooks.PreToolUse").map((entry) =>
		asRecord(entry, "hooks.PreToolUse entry"),
	);
	assert.equal(matchers.length, 1);
	const matcher = matchers[0] ?? {};
	assert.equal(matcher.matcher, "Bash");
	const hooks = asArray(matcher.hooks, "hooks.PreToolUse[0].hooks").map((entry) =>
		asRecord(entry, "hook"),
	);
	assert.equal(hooks.length, 1);
	const hook = hooks.at(0) ?? {};
	assert.equal(hook.type, "command");
	return asString(hook.command, "the hook command");
}

/** Starts the registered command the way Claude Code starts a hook: in a shell, with the tool call on stdin. */
function runConfiguredHook(input: string) {
	return spawnSync("sh", ["-c", registeredCommand()], {
		encoding: "utf8",
		env: { ...process.env, CLAUDE_PROJECT_DIR: projectDir },
		input,
	});
}

const bashCall = (command: string): string =>
	JSON.stringify({ hook_event_name: "PreToolUse", tool_name: "Bash", tool_input: { command } });

void test("the registered hook denies a skipped hook with exit 2 and the rule on stderr", () => {
	for (const command of FAILURE_SHAPES) {
		const result = runConfiguredHook(bashCall(command));
		assert.equal(result.status, 2, result.stderr);
		assert.match(result.stderr, /Do not skip repository Git hooks\./u);
		assert.match(result.stderr, /Fix the hook failure/u);
		assert.equal(result.stdout, "");
	}
});

void test("the registered hook allows an ordinary commit and writes nothing", () => {
	const result = runConfiguredHook(bashCall('git commit -m "fix: example" && git push -n'));
	assert.equal(result.status, 0, result.stderr);
	assert.equal(result.stdout, "");
	assert.equal(result.stderr, "");
});

void test("the registered hook does not log or echo the command", () => {
	const marker = "marker-4f0c9a1e";
	const refused = runConfiguredHook(bashCall(`git commit --no-verify -m ${marker}`));
	assert.equal(refused.status, 2);
	assert.doesNotMatch(refused.stderr + refused.stdout, new RegExp(marker, "u"));
});

void test("the registered hook allows a payload it cannot read", () => {
	for (const input of [
		"",
		"not json",
		"[]",
		JSON.stringify({ tool_name: "Read", tool_input: {} }),
	]) {
		const result = runConfiguredHook(input);
		assert.equal(result.status, 0, result.stderr);
		assert.equal(result.stderr, "");
	}
});
