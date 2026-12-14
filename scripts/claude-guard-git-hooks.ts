/**
 * Claude Code `PreToolUse` hook for the Bash tool: it refuses a command that skips the repository's
 * Git hooks. `.claude/settings.json` starts it for each Bash command and passes the tool call as JSON
 * on stdin. Exit code 2 denies the command and gives stderr to the agent; any other exit allows it.
 *
 * The rule is "do not skip repository Git hooks" (`AGENTS.md` § Verifying). Four bypasses are refused:
 *
 *   --no-verify          on `git commit`, `git push`, and the other subcommands that run hooks, and
 *                        `-n` on `git commit` only: `git push -n` is a dry run.
 *   core.hooksPath       set by `git -c`, `--config-env`, `git config`, `GIT_CONFIG_KEY_<n>` or
 *                        `GIT_CONFIG_PARAMETERS`. A hook gate that a command can redirect is no gate.
 *   vp.hooks.disabled    turned on by the same routes. `.vite-hooks/run` reads it as "skip the hooks".
 *   VP_GIT_HOOKS=0, HUSKY=0   the two variables that `.vite-hooks/run` also reads as "skip".
 *
 * Other configuration, reads, and the recovery that `scripts/enable-hooks.ts` recommends
 * (`git config --unset core.hooksPath`) stay allowed.
 *
 * This is a guard against the shapes that happened, not a sandbox. It reads shell words and no more:
 * quotes, redirections, the command separators, `$(…)` and backticks (also inside double quotes, where
 * the shell runs them), heredoc bodies, `bash -c`, `eval`, and `env`-like prefixes. It does not read
 * a variable, a script file, or a heredoc with an unquoted delimiter. A refused flag in plain quoted
 * text, such as a commit message, is no command and stays allowed. A payload it cannot read is
 * allowed: a broken guard must not stop all work. It writes nothing but the denial, and the denial
 * names the rule, never the command.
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

/** `git config` options that read, remove or edit, and never assign a value. */
const CONFIG_NO_ASSIGNMENT = /^(?:--get.*|--list|-l|--unset|--unset-all|--edit|-e|--help|-h)$/u;
/** `git config` subcommands that never assign, and `set`, which does. */
const CONFIG_SUBCOMMANDS = new Set([
	"edit",
	"get",
	"list",
	"remove-section",
	"rename-section",
	"unset",
]);
const CONFIG_VALUE_OPTIONS = new Set([
	"--blob",
	"--comment",
	"--default",
	"--file",
	"--type",
	"-f",
	"-t",
]);

/** What Git reads as false for a boolean setting. */
const FALSE_VALUE = /^(?:false|no|off|0|)$/iu;

const MAX_NESTING = 3;

interface Heredoc {
	readonly delimiter: string;
	readonly stripTabs: boolean;
}

/** The commands that the lexer found, and the index after the text it read. */
interface Lexed {
	readonly commands: string[][];
	readonly next: number;
}

/** The text of the single-quoted string that opens at `start`, and the index after it. */
function singleQuoted(source: string, start: number): { text: string; next: number } {
	const end = source.indexOf("'", start + 1);
	const stop = end === -1 ? source.length : end;
	return { text: source.slice(start + 1, stop), next: stop + 1 };
}

/**
 * The text of the double-quoted string that opens at `start`, and the index after it. The shell runs
 * `$(…)` and backticks in it, so their commands go to `commands`; their text is not part of the word.
 */
function doubleQuoted(
	source: string,
	start: number,
	commands: string[][],
): { text: string; next: number } {
	let text = "";
	let i = start + 1;
	while (i < source.length && source.charAt(i) !== '"') {
		const c = source.charAt(i);
		const next = source.charAt(i + 1);
		if (c === "$" && next === "(") {
			const inner = lex(source, i + 2, true);
			commands.push(...inner.commands);
			i = inner.next;
		} else if (c === "`") {
			const end = source.indexOf("`", i + 1);
			const stop = end === -1 ? source.length : end;
			commands.push(...lex(source.slice(i + 1, stop), 0, false).commands);
			i = stop + 1;
		} else if (c === "\\" && next !== "" && '"\\$`\n'.includes(next)) {
			text += next === "\n" ? "" : next;
			i += 2;
		} else {
			text += c;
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
 * The commands in `source` from `start`, each as its shell words with quotes and escapes removed. A
 * separator ends a command: `;`, `|`, `&`, a newline, a parenthesis, a backtick. Comments, redirections
 * and heredoc bodies are dropped. With `nested`, the lexer stops after the `)` that closes the `$(`
 * before `start`.
 */
function lex(source: string, start: number, nested: boolean): Lexed {
	const commands: string[][] = [];
	let words: string[] = [];
	// One object, not several `let`s: a closure assigns them, and type narrowing does not see that.
	const current = { depth: 0, inWord: false, redirected: false, word: "" };
	let heredocs: Heredoc[] = [];

	const append = (text: string): void => {
		current.word += text;
		current.inWord = true;
	};
	const endWord = (): void => {
		if (current.inWord && !current.redirected) {
			words.push(current.word);
		}
		current.redirected &&= !current.inWord;
		current.word = "";
		current.inWord = false;
	};
	const endCommand = (): void => {
		endWord();
		current.redirected = false;
		if (words.length > 0) {
			commands.push(words);
		}
		words = [];
	};

	/** The index after a `<<` heredoc operator at `at`; its body is skipped at the next newline. */
	const startHeredoc = (at: number): number => {
		endWord();
		const { heredoc, next } = heredocAt(source, at);
		if (heredoc !== undefined) {
			heredocs.push(heredoc);
		}
		return next;
	};
	/** The index after a redirection at `at`: its descriptor, its operator and the word after it are dropped. */
	const startRedirection = (at: number): number => {
		if (/^\d+$/u.test(current.word)) {
			current.word = "";
			current.inWord = false;
		}
		endWord();
		current.redirected = true;
		// `<<<` is one operator: its first `<` must not leave `<<` behind as a heredoc.
		return at + (/^(?:<<<|>>|>&)/u.exec(source.slice(at, at + 3))?.[0].length ?? 1);
	};
	const separate = (c: string): void => {
		endCommand();
		if (c === "(") {
			current.depth += 1;
		} else if (c === ")") {
			current.depth -= 1;
		}
	};

	let i = start;
	while (i < source.length) {
		const c = source.charAt(i);
		if (c === "\\") {
			const next = source.charAt(i + 1);
			if (next !== "\n") {
				append(next);
			}
			i += 2;
		} else if (c === "'" || c === '"') {
			const quoted = c === "'" ? singleQuoted(source, i) : doubleQuoted(source, i, commands);
			append(quoted.text);
			i = quoted.next;
		} else if (c === "#" && !current.inWord) {
			const end = source.indexOf("\n", i);
			i = end === -1 ? source.length : end;
		} else if (c === "\n") {
			endCommand();
			i = afterHeredocBodies(source, i + 1, heredocs);
			heredocs = [];
		} else if (" \t\r".includes(c)) {
			endWord();
			i += 1;
		} else if (c === ")" && nested && current.depth === 0) {
			endCommand();
			return { commands, next: i + 1 };
		} else if (";|&()`".includes(c)) {
			separate(c);
			i += 1;
		} else if (source.startsWith("<<", i) && !source.startsWith("<<<", i)) {
			i = startHeredoc(i);
		} else if ("<>".includes(c)) {
			i = startRedirection(i);
		} else {
			append(c);
			i += 1;
		}
	}
	endCommand();
	return { commands, next: i };
}

/** The shell words of each command in `source`; see `lex`. */
export const shellCommands = (source: string): string[][] => lex(source, 0, false).commands;

const OVERRIDES_HOOKS_PATH = "overrides core.hooksPath";
const DISABLES_HOOKS = "turns the hooks off with vp.hooks.disabled";
const HOOK_KEYS = ["core.hookspath", "vp.hooks.disabled"];

/**
 * Why setting the Git configuration `key` skips the hooks, or `undefined`. A `value` of `undefined`
 * stands for a value that is unknown or missing, which `vp.hooks.disabled` reads as true.
 */
function keyReason(key: string, value?: string): string | undefined {
	const name = key.toLowerCase();
	if (name === "core.hookspath") {
		return OVERRIDES_HOOKS_PATH;
	}
	return name === "vp.hooks.disabled" && (value === undefined || !FALSE_VALUE.test(value))
		? DISABLES_HOOKS
		: undefined;
}

/** Why the environment assignment skips the hooks, or `undefined`. */
function environmentReason(assignment: string): string | undefined {
	const equals = assignment.indexOf("=");
	const name = assignment.slice(0, equals);
	const value = assignment.slice(equals + 1);
	if (/^GIT_CONFIG_KEY_\d+$/u.test(name)) {
		return keyReason(value);
	}
	if (name === "GIT_CONFIG_PARAMETERS") {
		const key = HOOK_KEYS.find((hookKey) => value.toLowerCase().includes(hookKey));
		return key === undefined ? undefined : keyReason(key);
	}
	if ((name === "VP_GIT_HOOKS" || name === "HUSKY") && value === "0") {
		return `sets ${name}=0, which turns the hooks off`;
	}
	return undefined;
}

/**
 * Why the arguments of `git` skip the hooks, or `undefined`. `args` is everything after `git`.
 */
function gitReason(args: readonly string[]): string | undefined {
	let i = 0;
	for (; i < args.length; i += 1) {
		const arg = args[i] ?? "";
		if (arg === "-c") {
			const [key = "", ...value] = (args[i + 1] ?? "").split("=");
			const reason = keyReason(key, value.length === 0 ? undefined : value.join("="));
			if (reason !== undefined) {
				return reason;
			}
			i += 1;
		} else if (arg === "--config-env" || arg.startsWith("--config-env=")) {
			// The value is in a variable that this guard cannot read.
			const pair = arg === "--config-env" ? (args[i + 1] ?? "") : arg.slice("--config-env=".length);
			const reason = keyReason(pair.split("=")[0] ?? "");
			if (reason !== undefined) {
				return reason;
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
		return configReason(rest);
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

/** Why `git config <args>` skips the hooks, or `undefined`. Reads, removals and other keys are allowed. */
function configReason(args: readonly string[]): string | undefined {
	const positional: string[] = [];
	for (let i = 0; i < args.length; i += 1) {
		const arg = args[i] ?? "";
		if (CONFIG_NO_ASSIGNMENT.test(arg)) {
			return undefined;
		}
		if (CONFIG_VALUE_OPTIONS.has(arg)) {
			i += 1;
		} else if (!arg.startsWith("-")) {
			positional.push(arg);
		}
	}
	if (positional[0] === "set") {
		positional.shift();
	} else if (CONFIG_SUBCOMMANDS.has(positional[0] ?? "")) {
		return undefined;
	}
	const [key = "", value] = positional;
	return value === undefined ? undefined : keyReason(key, value);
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
