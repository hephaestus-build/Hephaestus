import { execFileSync } from "node:child_process";
import { existsSync, readdirSync, readFileSync } from "node:fs";
import path from "node:path";

import {
	BASELINE_DIRECTORY,
	DEBT_MARKER,
	isDebt,
	storeEntry,
} from "./lib/architecture-baselines.ts";
import { debtBase } from "./lib/debt-ratchet.ts";
import { environmentWithoutGitRepository } from "./lib/git-environment.ts";
import { readObjects } from "./lib/git-objects.ts";
import { CAPTURE_LIMIT_BYTES } from "./lib/process.ts";

export { BASELINE_DIRECTORY, DEBT_MARKER, isDebt } from "./lib/architecture-baselines.ts";

interface Entry {
	readonly reason: string;
	readonly line: number;
}

// These callers still use the same Git types after the repository and commit packages move.
const moves = new Map<string, string>();
for (const [caller, type, from, to] of [
	["GitChanges", "GitCloneUrl", "workdir", "sync"],
	["GitChanges", "GitCredentials", "workdir", "sync"],
	["GitChanges", "GitRepositoryManager", "workdir", "sync"],
	["GitChanges", "RepositoryDiff", "workdir", "sync"],
	["GitCommitAuthors", "CommitDetails", "commit", "entities"],
	["GitCommits", "CommitDetails", "commit", "entities"],
	["GitCommits", "GitRepositoryManager", "workdir", "sync"],
	["GitFiles", "GitRepositoryManager", "workdir", "sync"],
] as const) {
	const prefix = `context.entities.items.integrations.scm.git.${caller} -> context.integrations.git.`;
	moves.set(`${prefix}${to}.${type}`, `${prefix}${from}.${type}`);
}

// Each of these dependencies changed its package. Both ends of the edge must still match.
for (const [after, before] of [
	[
		"mentoring.integrations.slack.adapter.PersonalMessageData -> mentoring.privacy.export.ConversationAccountErasure",
		"mentoring.integrations.slack.adapter.PersonalMessageData -> mentoring.export.ConversationAccountErasure",
	],
	[
		"mentoring.integrations.slack.adapter.PersonalMessageData -> mentoring.privacy.export.ConversationContent",
		"mentoring.integrations.slack.adapter.PersonalMessageData -> mentoring.export.ConversationContent",
	],
	[
		"mentoring.integrations.slack.adapter.SlackDirectMessageErasureAdapter -> mentoring.privacy.export.ConversationAccountErasure",
		"mentoring.integrations.slack.adapter.SlackDirectMessageErasureAdapter -> mentoring.export.ConversationAccountErasure",
	],
	[
		"mentoring.integrations.slack.adapter.SlackDirectMessageErasureAdapter -> mentoring.privacy.export.ConversationContent",
		"mentoring.integrations.slack.adapter.SlackDirectMessageErasureAdapter -> mentoring.export.ConversationContent",
	],
	[
		"reviews.mcp.GetReviewCallTool -> reviews.runs.ReviewSummaryQueryService",
		"reviews.mcp.GetReviewCallTool -> reviews.review.ReviewSummaryQueryService",
	],
	[
		"reviews.mcp.GetReviewCallTool -> reviews.runs.WorkReadAccess",
		"reviews.mcp.GetReviewCallTool -> reviews.review.WorkReadAccess",
	],
	[
		"reviews.mcp.GetReviewCallTool -> reviews.runs.model.Review",
		"reviews.mcp.GetReviewCallTool -> reviews.review.model.Review",
	],
	[
		"reviews.mcp.GetReviewCallTool -> reviews.checks.spi.ReviewOrigin",
		"reviews.mcp.GetReviewCallTool -> reviews.spi.ReviewOrigin",
	],
	[
		"reviews.mcp.ListReviewCallsTool -> reviews.runs.dto.ReviewContentState",
		"reviews.mcp.ListReviewCallsTool -> reviews.review.dto.ReviewContentState",
	],
] as const) {
	moves.set(after, before);
}

function wasListed(name: string, key: string, version: ReadonlyMap<string, Entry>) {
	if (version.has(key)) {
		return true;
	}
	const previous = name === "server-parts.txt" ? moves.get(key) : undefined;
	return previous !== undefined && version.has(previous);
}

function entries(name: string, source: string): Map<string, Entry> {
	const result = new Map<string, Entry>();
	for (const [index, raw] of source.split("\n").entries()) {
		const entry = storeEntry(raw);
		if (!entry) {
			continue;
		}
		const { key, reason } = entry;
		if (result.has(key)) {
			throw new Error(`${name}:${String(index + 1)}: duplicate entry for ${key}.`);
		}
		result.set(key, { reason, line: index + 1 });
	}
	return result;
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

function hasDebtList(name: string, source: string, base?: string) {
	// Java ends a line at a lone carriage return too, so a comment could hide an entry from this gate.
	if (/\r(?!\n)/u.test(source)) {
		throw new Error(`${name}: remove the carriage return that does not end a line.`);
	}
	if (!isDebt(source)) {
		if (base !== undefined && isDebt(base)) {
			throw new Error(`${name}: restore the first line "${DEBT_MARKER}".`);
		}
		return false;
	}
	return true;
}

export function baselineCount(name: string, source: string, base?: string): DebtCount[] {
	if (!hasDebtList(name, source, base)) {
		return [];
	}
	const previous = entries(name, base ?? "");
	const frozen =
		base !== undefined &&
		[
			"moved-mentoring-packages.txt",
			"server-parts.txt",
			"review-cases.txt",
			"learning-workflows.txt",
			"mentoring-slack.txt",
			"server-tables.txt",
			"server-database.txt",
			"webapp-structure.txt",
		].includes(name);
	const current = entries(name, source);
	const problems: string[] = [];
	for (const [key, entry] of current) {
		if (
			[
				"server-parts.txt",
				"review-cases.txt",
				"learning-workflows.txt",
				"mentoring-slack.txt",
				"server-tables.txt",
				"server-database.txt",
			].includes(name) &&
			entry.reason === ""
		) {
			problems.push(`${name}:${String(entry.line)}: add the owner of ${key} after " | ".`);
			continue;
		}
		// A rename changes a name in foreign-uses.txt, so only the number of its lines is compared.
		const oldKey = name === "server-parts.txt" ? moves.get(key) : undefined;
		if (oldKey !== undefined && current.has(oldKey)) {
			problems.push(`${name}:${String(entry.line)}: remove the previous name of ${key}.`);
			continue;
		}
		if (wasListed(name, key, previous) || name === "foreign-uses.txt") {
			continue;
		}

		if (frozen) {
			problems.push(
				`${name}:${String(entry.line)}: this list can only shrink, so it cannot take ${key}. Use an interface that the owner publishes, or add one to the owner: docs/contributor/system-design.mdx.`,
			);
		} else if (entry.reason === "") {
			problems.push(
				`${name}:${String(entry.line)}: ${key}. Append " | " and a one-line reason for this exception.`,
			);
		}
	}
	return [{ baseline: name.replace(/\.txt$/u, ""), total: current.size, problems }];
}

/** These lists must shrink while the pull request that introduced them is still open. */
const SHRINKS_FROM_ITS_FIRST_VERSION = new Set([
	"server-parts.txt",
	"review-cases.txt",
	"learning-workflows.txt",
	"mentoring-slack.txt",
	"server-tables.txt",
	"server-database.txt",
	"webapp-structure.txt",
]);

/** The commits after the base that added or changed each list, the newest first. */
function changesOfLists(cwd: string, base: string): Map<string, string[]> {
	const changes = new Map<string, string[]>();
	let commit = "";
	// Without `--no-renames`, a list that replaces a similar one is a rename, which the filter leaves out.
	for (const line of git(
		[
			"log",
			"--first-parent",
			"--no-renames",
			"--diff-filter=AM",
			"--name-only",
			"--format=commit %H",
			`${base}..HEAD`,
			"--",
			BASELINE_DIRECTORY,
		],
		cwd,
	).split("\n")) {
		if (line.startsWith("commit ")) {
			commit = line.slice("commit ".length);
		} else if (line !== "") {
			const name = path.posix.relative(BASELINE_DIRECTORY, line);
			changes.set(name, [...(changes.get(name) ?? []), commit]);
		}
	}
	return changes;
}

const object = (commit: string, name: string) => `${commit}:${BASELINE_DIRECTORY}/${name}`;

export function measure(cwd: string, revision: string | undefined): DebtCount[] {
	const listed =
		revision === undefined
			? new Set<string>()
			: new Set(
					git(["ls-tree", "--name-only", `${revision}:${BASELINE_DIRECTORY}`], cwd)
						.split("\n")
						.filter((name) => name !== ""),
				);
	const introduced = new Map(
		revision === undefined
			? []
			: [...changesOfLists(cwd, revision)].filter(
					([name]) => !listed.has(name) && SHRINKS_FROM_ITS_FIRST_VERSION.has(name),
				),
	);
	const lists = readObjects(cwd, [
		...(revision === undefined ? [] : [...listed].map((name) => object(revision, name))),
		...[...introduced].flatMap(([name, commits]) => commits.map((commit) => object(commit, name))),
	]);
	const source = (commit: string, name: string) => {
		const found = lists.get(object(commit, name));
		if (found === undefined) {
			throw new Error(`${name}: Git cannot read it at ${commit}.`);
		}
		return found;
	};
	const before = (name: string, base: string): string | undefined => {
		if (listed.has(name)) {
			return source(base, name);
		}
		const versions = introduced.get(name)?.map((commit) => entries(name, source(commit, name)));
		if (versions === undefined) {
			return;
		}
		// A key that disappeared in any earlier version cannot come back.
		const kept = [...(versions[0]?.keys() ?? [])].filter((key) =>
			versions.every((version) => wasListed(name, key, version)),
		);
		return [DEBT_MARKER, ...kept].join("\n");
	};
	const directory = path.join(cwd, BASELINE_DIRECTORY);
	const current = revision !== undefined && !existsSync(directory) ? [] : readdirSync(directory);
	const now = (name: string) => {
		const file = path.join(cwd, BASELINE_DIRECTORY, name);
		return existsSync(file) ? readFileSync(file, "utf8") : "";
	};
	return current
		.filter((name) => name.endsWith(".txt"))
		.toSorted()
		.flatMap((name) => {
			const text = now(name);
			const base = revision === undefined ? text : before(name, revision);
			const counts = baselineCount(name, text, base);
			const count = counts[0];
			if (
				base !== undefined &&
				isDebt(base) &&
				count !== undefined &&
				count.problems.length === 0
			) {
				const allowed = baselineCount(name, base, base)[0]?.total ?? 0;
				if (count.total > allowed) {
					throw new Error(`${name} grew from ${String(allowed)} to ${String(count.total)}`);
				}
			}
			return counts;
		});
}

/** Integration folders that are part of the core. Every other folder under `integration/` is an adapter. */
const KERNEL = new Set(["core", "identity"]);

const PROVIDER = "(?:GITHUB|GITLAB|SLACK|OUTLINE|FIGMA)";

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

const TABLE =
	/@(?:Table|JoinTable|CollectionTable)\(\s*name\s*=\s*"(?:\\")?(?<table>\w+)(?:\\")?"/gu;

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
	const root = path.join(cwd, "server/application/src/main/java/de/tum/cit/aet/hephaestus");
	if (!existsSync(root)) {
		throw new Error(`Missing Java source root ${root}`);
	}
	return javaFiles(root).map((file) => ({
		relative: path.relative(root, file),
		source: readFileSync(file, "utf8"),
	}));
}

if (import.meta.main) {
	const cwd = process.cwd();
	const snapshot = process.argv.includes("--snapshot");
	const revision = snapshot ? undefined : debtBase(BASELINE_DIRECTORY, cwd);
	const counts = measure(cwd, revision);
	const found = counts.flatMap((count) => count.problems);
	if (snapshot || process.argv.includes("--json")) {
		console.log(
			JSON.stringify({
				...Object.fromEntries(counts.map((count) => [count.baseline, count.total])),
				...metrics(leanness(sources(cwd))),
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
