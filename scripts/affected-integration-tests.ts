/**
 * Selects what a ready pull request runs beyond the `review` integration shard, so that a defect in
 * the code it changes fails on the pull request and not in the merge group:
 *
 *   node scripts/affected-integration-tests.ts --from <base sha>
 *
 * It writes two step outputs, or prints them outside GitHub Actions:
 *
 * - `classes`: the integration classes in the package of each changed Java file of the server
 *   application, main or test, comma-separated. The `Integration (affected)` job runs them
 *   (`HEPHAESTUS_INTEGRATION_AFFECTED`). When their estimated time is above `BUDGET_SECONDS`, only
 *   the classes that the pull request itself adds or changes stay. When these are above it too, none
 *   does. The merge group runs every class, and a warning on the pull request says how many wait for
 *   it: a green pull request must not hide a skipped class. The log of the step names them.
 *   When `repository` is true, `REPOSITORY_CHECK` runs too, outside the budget.
 * - `repository`: whether a Spring Data repository or a fragment that one extends changed. The
 *   database tests then run on the pull request, as they do for a migration.
 *
 * docs/contributor/ci-cd.mdx § Server suites on pull requests.
 */
import { execFileSync, spawnSync } from "node:child_process";
import { appendFileSync, readFileSync } from "node:fs";
import path from "node:path";
import process from "node:process";
import { pathToFileURL } from "node:url";
import { parseArgs } from "node:util";

import { COMMITTED, type Durations, parseDurations } from "./lib/integration-durations.ts";
import { parseJson } from "./lib/json.ts";

const MAIN = "server/application/src/main/java/";
const TEST = "server/application/src/test/java/";
/** Below the 25-minute limit of one integration shard, with room for a slower runner. */
export const BUDGET_SECONDS = 15 * 60;
/** A class that the durations file does not hold yet, such as a new one, with a boot of its own. */
const UNRECORDED_SECONDS = 30;
// Two JVMs share a runner when we record class times. The affected job has the runner to itself
// in one JVM, so only the recorded class work needs a discount. Context starts are separate.
const SINGLE_JVM_WORK_FACTOR = 0.81;
/** Calls each method that the repositories of the application declare, so it can fail for a repository of any package. */
export const REPOSITORY_CHECK = `${TEST}de/tum/cit/aet/hephaestus/platform/tenancy/RepositoryMethodsTenancyIntegrationTest.java`;

export interface Affected {
	readonly classes: readonly string[];
	/** The selected classes that the time budget leaves to the merge group. */
	readonly leftOut: readonly string[];
	readonly repository: boolean;
	/** The estimated seconds of `classes` and `leftOut`, with one boot of each test context they share. */
	readonly seconds: number;
}

function className(file: string): string {
	return file.slice(TEST.length, -".java".length).replaceAll("/", ".");
}

/** The seconds that the classes take in one JVM, from the committed durations. */
export function estimate(classes: readonly string[], durations: Durations): number {
	const contexts = new Set<string>();
	let seconds = 0;
	for (const name of classes) {
		const recorded = durations.seconds[name];
		seconds += recorded === undefined ? UNRECORDED_SECONDS : recorded * SINGLE_JVM_WORK_FACTOR;
		const context = durations.contexts[name];
		if (context !== undefined) {
			contexts.add(context);
		}
	}
	for (const context of contexts) {
		seconds += durations.boots[context] ?? 0;
	}
	return seconds;
}

/**
 * @param changed the paths that the pull request adds, changes or deletes
 * @param testFiles every path under the test source root at the head
 * @param repositorySources the Spring Data repositories, including those removed by the change
 * @param excludedTests the files that the integration task does not run
 * @param integrationTests files with an explicit or inherited integration tag
 */
export function affected(
	changed: readonly string[],
	testFiles: readonly string[],
	repositorySources: ReadonlyMap<string, string>,
	durations: Durations,
	excludedTests: ReadonlySet<string> = new Set(),
	integrationTests: ReadonlySet<string> = new Set(),
): Affected {
	const packages = new Set(
		changed
			.filter((file) => file.endsWith(".java") && (file.startsWith(MAIN) || file.startsWith(TEST)))
			.map((file) =>
				path.posix.dirname(file.slice(file.startsWith(MAIN) ? MAIN.length : TEST.length)),
			),
	);
	const beside = testFiles
		.filter((file) => file.startsWith(TEST) && file.endsWith(".java"))
		.filter((file) => file.endsWith("IntegrationTest.java") || integrationTests.has(file))
		.filter((file) => !excludedTests.has(file))
		.filter((file) => packages.has(path.posix.dirname(file.slice(TEST.length))))
		.map(className)
		.toSorted();
	const repository = changed.some((file) => {
		if (!file.startsWith(MAIN)) {
			return false;
		}
		if (repositorySources.has(file)) {
			return true;
		}
		// Spring Data finds a fragment's implementation by the `Impl` suffix on its interface's name,
		// and the repository that extends the interface builds it. A database test slice then needs
		// every bean that the implementation needs.
		const fragment = /(?<name>\w+)Impl\.java$/u.exec(file)?.groups?.name;
		if (fragment === undefined) {
			return false;
		}
		const extendsFragment = new RegExp(
			String.raw`interface\s+\w+\s+extends\s[^{]*\b${fragment}\b`,
			"u",
		);
		return [...repositorySources.values()].some((source) => extendsFragment.test(source));
	});
	const own = new Set(changed.filter((file) => file.startsWith(TEST)).map(className));
	const fits = (names: readonly string[]) => estimate(names, durations) <= BUDGET_SECONDS;
	const withinBudget =
		[beside, beside.filter((name) => own.has(name))].find((names) => fits(names)) ?? [];
	// Outside the budget, so that the check never pushes out a class beside the change.
	const check =
		repository && testFiles.includes(REPOSITORY_CHECK) ? [className(REPOSITORY_CHECK)] : [];
	const classes = [...new Set([...withinBudget, ...check])].toSorted();
	const selected = [...new Set([...beside, ...check])];
	return {
		classes,
		leftOut: selected.filter((name) => !classes.includes(name)),
		repository,
		seconds: estimate(selected, durations),
	};
}

/**
 * The workflow command that shows on the pull request that the budget left classes out, or none. It has no
 * names: a runner cuts an annotation at 4096 characters without a word, which is about 45 classes.
 */
export function annotation({ classes, leftOut, seconds }: Affected): string | undefined {
	if (leftOut.length === 0) {
		return undefined;
	}
	const minutes = (seconds / 60).toFixed(1);
	const reason = `The integration classes selected for this change take about ${minutes} min, more than ${BUDGET_SECONDS / 60}.`;
	const runs =
		classes.length === 0
			? "The job Integration (affected) runs none of them"
			: `The job Integration (affected) runs ${classes.length} of them`;
	return `::warning title=Integration classes not run::${reason} ${runs}. The merge group runs the other ${leftOut.length}, and the log of this step names them. The label ci:full runs them before the queue.`;
}

function git(...args: string[]): string[] {
	return execFileSync("git", args, { encoding: "utf8", maxBuffer: 64 * 1024 * 1024 })
		.split("\n")
		.filter((line) => line !== "");
}

/** Git grep exits 1 when no file matches. */
function gitGrep(directory: string, patterns: string[], revisions: string[] = []): string[] {
	const found = spawnSync(
		"git",
		[
			"grep",
			"-lE",
			...patterns.flatMap((pattern) => ["-e", pattern]),
			...revisions,
			"--",
			directory,
		],
		{
			encoding: "utf8",
			maxBuffer: 64 * 1024 * 1024,
		},
	);
	if (found.status !== 0 && found.status !== 1) {
		throw new Error(`git grep failed: ${found.stderr}`);
	}
	return found.stdout.split("\n").filter((line) => line !== "");
}

function repositories(base: string): Map<string, string> {
	const sources = new Map<string, string>();
	// In a clone without old file contents, `git grep` would fetch each file of the base in a request of its own.
	// This diff fetches them together.
	git("diff", "--shortstat", "--no-renames", base, "HEAD", "--", MAIN);
	// The Spring Data type decides, not the file name: a query interface has another name, and an
	// entity or a Spring Security store can end in `Repository`. A source imports the type or names it
	// in full. Both trees, so that deleting a repository selects the database tests too.
	for (const match of gitGrep(
		MAIN,
		["org[.]springframework[.]data[.].*Repository[;<]"],
		["HEAD", base],
	)) {
		const file = match.slice(match.indexOf(":") + 1);
		if (!sources.has(file)) {
			sources.set(file, git("show", match).join("\n"));
		}
	}
	return sources;
}

function main(): void {
	const { values } = parseArgs({ options: { from: { type: "string" } } });
	if (values.from === undefined || values.from === "") {
		throw new Error("Usage: affected-integration-tests.ts --from <base sha>");
	}
	// A pull request's checkout is its merge with the base, so the two-dot diff is its own change.
	const changed = git(
		"diff",
		"--name-only",
		"--no-renames",
		values.from,
		"HEAD",
		"--",
		"server/application/src",
	);
	const excluded = gitGrep(TEST, [
		'@Tag[(]"(database|live)"[)]',
		"^@Live.*Test",
		"extends [[:alnum:]_]*Live[[:alnum:]_]*IntegrationTest",
		"abstract class [[:alnum:]_]*IntegrationTest",
	]);
	const integration = gitGrep(TEST, [
		'@Tag[(]"integration"[)]',
		"extends [[:alnum:]_]*IntegrationTest",
	]);
	const result = affected(
		changed,
		git("ls-files", "--", TEST),
		repositories(values.from),
		parseDurations(parseJson(readFileSync(COMMITTED, "utf8")), COMMITTED),
		new Set(excluded),
		new Set(integration),
	);
	console.log(`Affected integration classes: ${result.classes.length}`);
	for (const name of result.classes) {
		console.log(`  ${name}`);
	}
	const warning = annotation(result);
	if (warning !== undefined) {
		console.log(warning);
		for (const name of result.leftOut) {
			console.log(`  left out: ${name}`);
		}
	}
	console.log(`A repository changed: ${result.repository}`);
	const lines = `classes=${result.classes.join(",")}\nrepository=${result.repository}\n`;
	if (process.env.GITHUB_OUTPUT === undefined) {
		process.stdout.write(lines);
	} else {
		appendFileSync(process.env.GITHUB_OUTPUT, lines);
	}
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? "").href) {
	main();
}
