/**
 * Claude Code `PreToolUse` hook for the Bash tool: it refuses a command that skips the repository's
 * Git hooks. `.claude/settings.json` starts it for each Bash command and passes the tool call as JSON
 * on stdin. Exit code 2 denies the command and gives stderr to the agent; any other exit allows it.
 *
 * The rule is "do not skip repository Git hooks" (`AGENTS.md` § Verifying). Four bypasses are refused:
 *
 *   --no-verify          on `git commit`, `git push`, and the other subcommands that run hooks, and
 *                        `-n` on `git commit` only: `git push -n` is a dry run.
 *   core.hooksPath       set with `git -c`, `--config-env`, `GIT_CONFIG_KEY_<n>`, or
 *                        `GIT_CONFIG_PARAMETERS`. A Git hook gate that a command can redirect is no gate.
 *   VP_GIT_HOOKS=0, HUSKY=0   the two variables `.vite-hooks/run` treats as "skip".
 *   `git config` writes  `vp.hooks.disabled` and an alias are as good a bypass as `core.hooksPath`,
 *                        and the configuration is shared by every worktree of the clone.
 *
 * This is a guard against the shapes that happened, not a sandbox. It reads shell words, and no more:
 * quotes, the command separators, `$(…)`, heredoc bodies, `bash -c`, `eval`, and `env`-like prefixes.
 * Command substitution inside double quotes stays inert, so a commit message may quote a refused flag.
 * A payload it cannot read is allowed: a broken guard must not stop all work. It writes nothing but the
 * denial, and the denial names the rule, never the command.
 *
 * It imports only `node:` modules, so it runs before `pnpm install`.
 */
import { basename } from "node:path/posix";

/** The sentence the agent reads, and the rule that `AGENTS.md` states. */
const RULE = "Do not skip repository Git hooks.";

/** A word that sets one environment variable. */
const ASSIGNMENT = /^[A-Za-z_][A-Za-z0-9_]*=/u;

/** `--no-verify`, or any abbreviation of it that Git accepts as that option (`--no-verif`). */
const NO_VERIFY = /^--no-v(?:e(?:r(?:i(?:f(?:y)?)?)?)?)?$/u;

/** Words that start a command without being one. */
const RESERVED = new Set(["!", "{", "}", "do", "elif", "else", "if", "then", "until", "while"]);

/** Commands that run another command, whose own options and assignments come first. */
const WRAPPERS = new Set(["builtin", "command", "env", "exec", "nohup", "time"]);

const SHELLS = new Set(["bash", "dash", "ksh", "sh", "zsh"]);

/** The Git subcommands that run a hook and take `--no-verify`. */
const HOOKED = new Set(["am", "cherry-pick", "commit", "merge", "push", "rebase", "revert"]);

/** Git options before the subcommand that take their value as the next word. */
const GIT_VALUE_OPTIONS = new Set([
	"-C",
	"--git-dir",
	"--namespace",
	"--super-prefix",
	"--work-tree",
]);

/** Long `git commit` options that take their value as the next word, whatever it looks like. */
const COMMIT_VALUE_OPTIONS = new Set([
	"--author",
	"--cleanup",
	"--date",
	"--file",
	"--fixup",
	"--message",
	"--pathspec-from-file",
	"--reedit-message",
	"--reuse-message",
	"--squash",
	"--template",
	"--trailer",
]);

/** Short `git commit` options whose value is the rest of the word, or the next word when the word ends. */
const COMMIT_VALUE_LETTERS = "mFCct";

/** Short `git commit` options whose value can be attached and has no next-word form, such as `-uall`. */
const COMMIT_ATTACHED_LETTERS = "uS";

const CONFIG_WRITE_OPTIONS = new Set([
	"--add",
	"--edit",
	"--remove-section",
	"--rename-section",
	"--replace-all",
	"--unset",
	"--unset-all",
	"-e",
]);
const CONFIG_WRITE_COMMANDS = new Set(["edit", "remove-section", "rename-section", "set", "unset"]);
const CONFIG_VALUE_OPTIONS = new Set([
	"--blob",
	"--comment",
	"--default",
	"--file",
	"--type",
	"-f",
	"-t",
]);

const MAX_NESTING = 3;

interface Heredoc {
	readonly delimiter: string;
	readonly stripTabs: boolean;
}

/** The text of the single-quoted string that opens at `start`, and the index after it. */
function singleQuoted(source: string, start: number): { text: string; next: number } {
	const end = source.indexOf("'", start + 1);
	const stop = end === -1 ? source.length : end;
	return { text: source.slice(start + 1, stop), next: stop + 1 };
}

/** The text of the double-quoted string that opens at `start`, and the index after it. */
function doubleQuoted(source: string, start: number): { text: string; next: number } {
	let text = "";
	let i = start + 1;
	while (i < source.length && source.charAt(i) !== '"') {
		const next = source.charAt(i + 1);
		if (source.charAt(i) === "\\" && next !== "" && '"\\$`\n'.includes(next)) {
			text += next === "\n" ? "" : next;
			i += 2;
		} else {
			text += source.charAt(i);
			i += 1;
		}
	}
	return { text, next: i + 1 };
}

/** The heredoc that the `<<` at `start` opens, and the index after its delimiter. */
function heredocAt(source: string, start: number): { heredoc?: Heredoc; next: number } {
	let i = start + 2;
	const stripTabs = source.charAt(i) === "-";
	i += stripTabs ? 1 : 0;
	while (source.charAt(i) === " " || source.charAt(i) === "\t") {
		i += 1;
	}
	let delimiter = "";
	while (i < source.length && !" \t\n;|&()<>".includes(source.charAt(i))) {
		delimiter += "'\"\\".includes(source.charAt(i)) ? "" : source.charAt(i);
		i += 1;
	}
	return delimiter === "" ? { next: i } : { heredoc: { delimiter, stripTabs }, next: i };
}

/** The index after the bodies of `heredocs`, which start at `start`, the line after their command. */
function afterHeredocBodies(source: string, start: number, heredocs: readonly Heredoc[]): number {
	let i = start;
	for (const { delimiter, stripTabs } of heredocs) {
		while (i < source.length) {
			const end = source.indexOf("\n", i);
			const line = source.slice(i, end === -1 ? source.length : end);
			i = end === -1 ? source.length : end + 1;
			if ((stripTabs ? line.replace(/^\t+/u, "") : line) === delimiter) {
				break;
			}
		}
	}
	return i;
}

/**
 * The shell words of each command in `source`, one list per command. Quotes and escapes are removed.
 * A separator ends the command: `;`, `|`, `&`, a newline, a parenthesis, a backtick. Comments and
 * heredoc bodies are dropped. Text inside double quotes is one inert word, `$(…)` included.
 */
export function shellCommands(source: string): string[][] {
	const commands: string[][] = [];
	let words: string[] = [];
	// One object, not two `let`s: a closure assigns them, and type narrowing does not see that.
	const current = { inWord: false, word: "" };
	let heredocs: Heredoc[] = [];

	const append = (text: string): void => {
		current.word += text;
		current.inWord = true;
	};
	const endWord = (): void => {
		if (current.inWord) {
			words.push(current.word);
		}
		current.word = "";
		current.inWord = false;
	};
	const endCommand = (): void => {
		endWord();
		if (words.length > 0) {
			commands.push(words);
		}
		words = [];
	};

	let i = 0;
	while (i < source.length) {
		const c = source.charAt(i);
		if (c === "\\") {
			const next = source.charAt(i + 1);
			if (next !== "\n") {
				append(next);
			}
			i += 2;
		} else if (c === "'" || c === '"') {
			const quoted = c === "'" ? singleQuoted(source, i) : doubleQuoted(source, i);
			append(quoted.text);
			i = quoted.next;
		} else if (c === "#" && !current.inWord) {
			const end = source.indexOf("\n", i);
			i = end === -1 ? source.length : end;
		} else if (c === "\n") {
			endCommand();
			i = afterHeredocBodies(source, i + 1, heredocs);
			heredocs = [];
		} else if (c === " " || c === "\t" || c === "\r") {
			endWord();
			i += 1;
		} else if (";|&()`".includes(c)) {
			endCommand();
			i += 1;
		} else if (source.startsWith("<<", i) && !source.startsWith("<<<", i)) {
			endWord();
			const { heredoc, next } = heredocAt(source, i);
			if (heredoc !== undefined) {
				heredocs.push(heredoc);
			}
			i = next;
		} else {
			append(c);
			i += 1;
		}
	}
	endCommand();
	return commands;
}

/** Why the environment assignment skips the hooks, or `undefined`. */
function environmentReason(assignment: string): string | undefined {
	const equals = assignment.indexOf("=");
	const name = assignment.slice(0, equals);
	const value = assignment.slice(equals + 1);
	if (/^GIT_CONFIG_KEY_\d+$/u.test(name) && value.toLowerCase() === "core.hookspath") {
		return "sets core.hooksPath in the environment";
	}
	if (name === "GIT_CONFIG_PARAMETERS" && /core\.hookspath/iu.test(value)) {
		return "sets core.hooksPath in the environment";
	}
	if ((name === "VP_GIT_HOOKS" || name === "HUSKY") && value === "0") {
		return `sets ${name}=0, which turns the hooks off`;
	}
	return undefined;
}

const HOOKS_PATH_REASON = "overrides core.hooksPath";
const isHooksPathKey = (key: string): boolean => key.toLowerCase() === "core.hookspath";

/**
 * Why the arguments of `git` skip the hooks, or `undefined`. `args` is everything after `git`.
 */
function gitReason(args: readonly string[]): string | undefined {
	let i = 0;
	for (; i < args.length; i += 1) {
		const arg = args[i] ?? "";
		if (arg === "-c") {
			if (isHooksPathKey((args[i + 1] ?? "").split("=")[0] ?? "")) {
				return HOOKS_PATH_REASON;
			}
			i += 1;
		} else if (arg === "--config-env" || arg.startsWith("--config-env=")) {
			const pair = arg === "--config-env" ? (args[i + 1] ?? "") : arg.slice("--config-env=".length);
			if (isHooksPathKey(pair.split("=")[0] ?? "")) {
				return HOOKS_PATH_REASON;
			}
			i += arg === "--config-env" ? 1 : 0;
		} else if (GIT_VALUE_OPTIONS.has(arg)) {
			i += 1;
		} else if (!arg.startsWith("-")) {
			break;
		}
	}
	const subcommand = args[i] ?? "";
	const rest = args.slice(i + 1);
	if (subcommand === "config") {
		return writesConfig(rest) ? "writes Git configuration" : undefined;
	}
	return HOOKED.has(subcommand) ? bypassReason(subcommand, rest) : undefined;
}

/** Why the options of a hooked subcommand skip its hooks, or `undefined`. */
function bypassReason(subcommand: string, args: readonly string[]): string | undefined {
	for (let i = 0; i < args.length; i += 1) {
		const arg = args[i] ?? "";
		if (arg === "--") {
			break;
		}
		if (arg.startsWith("--")) {
			if (NO_VERIFY.test(arg)) {
				return "uses --no-verify";
			}
			i += subcommand === "commit" && COMMIT_VALUE_OPTIONS.has(arg) ? 1 : 0;
		} else if (subcommand === "commit" && arg.startsWith("-")) {
			for (let k = 1; k < arg.length; k += 1) {
				const letter = arg.charAt(k);
				if (letter === "n") {
					return "uses -n, which skips the commit hooks";
				}
				if (COMMIT_VALUE_LETTERS.includes(letter) || COMMIT_ATTACHED_LETTERS.includes(letter)) {
					i += k === arg.length - 1 && COMMIT_VALUE_LETTERS.includes(letter) ? 1 : 0;
					break;
				}
			}
		}
	}
	return undefined;
}

/** Whether `git config <args>` changes the configuration. A single name or a read option only reads. */
function writesConfig(args: readonly string[]): boolean {
	let positional = 0;
	for (let i = 0; i < args.length; i += 1) {
		const arg = args[i] ?? "";
		if (arg.startsWith("--get") || ["--list", "-l", "--help", "-h"].includes(arg)) {
			return false;
		}
		if (CONFIG_WRITE_OPTIONS.has(arg)) {
			return true;
		}
		if (CONFIG_VALUE_OPTIONS.has(arg)) {
			i += 1;
		} else if (!arg.startsWith("-")) {
			positional += 1;
			if (positional === 1 && (arg === "get" || arg === "list")) {
				return false;
			}
			if (positional === 1 && CONFIG_WRITE_COMMANDS.has(arg)) {
				return true;
			}
		}
	}
	return positional >= 2;
}

/** The script of `bash -c <script>`, `sh -lc <script>` and the like, from the words after the shell. */
function shellScript(args: readonly string[]): string | undefined {
	const flag = args.findIndex((arg) => /^-[A-Za-z]*c[A-Za-z]*$/u.test(arg));
	return flag === -1 ? undefined : args[flag + 1];
}

/**
 * The assignments before the command of `words`, and where the command starts. Reserved words,
 * assignments and the wrappers `env`, `command` and `time` with their options come first.
 */
function commandStart(words: readonly string[]): { assignments: string[]; index: number } {
	const assignments: string[] = [];
	let i = 0;
	for (; i < words.length; i += 1) {
		const word = words[i] ?? "";
		if (ASSIGNMENT.test(word)) {
			assignments.push(word);
		} else if (WRAPPERS.has(basename(word))) {
			// `env -u NAME` and `env -C DIR` take a value; every other option stands alone.
			while ((words[i + 1] ?? "").startsWith("-")) {
				i += ["-u", "-C"].includes(words[i + 1] ?? "") ? 2 : 1;
			}
		} else if (!RESERVED.has(word)) {
			break;
		}
	}
	return { assignments, index: i };
}

/** Why one command, given as its words, skips the hooks, or `undefined`. */
function commandReason(words: readonly string[], nesting: number): string | undefined {
	const { assignments, index } = commandStart(words);
	const name = basename(words[index] ?? "");
	const args = words.slice(index + 1);
	if (name === "export") {
		assignments.push(...args.filter((arg) => ASSIGNMENT.test(arg)));
	}
	for (const assignment of assignments) {
		const reason = environmentReason(assignment);
		if (reason !== undefined) {
			return reason;
		}
	}
	if (name === "git") {
		return gitReason(args);
	}
	if (nesting >= MAX_NESTING) {
		return undefined;
	}
	if (SHELLS.has(name)) {
		return bypassOf(shellScript(args) ?? "", nesting + 1);
	}
	return name === "eval" ? bypassOf(args.join(" "), nesting + 1) : undefined;
}

/**
 * Why `command` skips the repository's Git hooks, or `undefined` when it does not. The reason is a
 * short phrase that completes "This command …". It never contains text of the command.
 */
export function bypassOf(command: string, nesting = 0): string | undefined {
	for (const words of shellCommands(command)) {
		const reason = commandReason(words, nesting);
		if (reason !== undefined) {
			return reason;
		}
	}
	return undefined;
}

/** What the agent reads on stderr when `bypassOf` named a reason. */
export function denial(reason: string): string {
	return `Blocked: ${RULE} This command ${reason}.\nA failed hook means the work has a defect or the checkout needs setup. Fix the hook failure, then run the command again without the bypass.\n`;
}

const isRecord = (value: unknown): value is Record<string, unknown> =>
	typeof value === "object" && value !== null && !Array.isArray(value);

/** The Bash command of a `PreToolUse` payload, or `undefined` for any other tool or shape. */
export function commandOf(payload: string): string | undefined {
	try {
		const call: unknown = JSON.parse(payload);
		if (!isRecord(call) || (call.tool_name !== undefined && call.tool_name !== "Bash")) {
			return undefined;
		}
		const input = call.tool_input;
		return isRecord(input) && typeof input.command === "string" ? input.command : undefined;
	} catch {
		return undefined;
	}
}

async function main(): Promise<void> {
	let payload = "";
	for await (const chunk of process.stdin) {
		payload += String(chunk);
	}
	const reason = bypassOf(commandOf(payload) ?? "");
	if (reason !== undefined) {
		process.stderr.write(denial(reason));
		process.exitCode = 2;
	}
}

if (import.meta.main) {
	await main();
}
