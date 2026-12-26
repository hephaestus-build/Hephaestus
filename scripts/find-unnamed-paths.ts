// Tells CI whether a diff changes a path that no quality leg names, such as a new top-level folder. Such a diff runs
// every leg, so a path that nobody added to the filters is never a path that nothing checks. It runs in `detect-changes`,
// before any package is installed, so it reads the filters without a YAML parser.

import { execFileSync } from "node:child_process";
import { appendFileSync, readFileSync } from "node:fs";
import path from "node:path";
import process from "node:process";

import { CAPTURE_LIMIT_BYTES } from "./lib/process.ts";

const qualityLegs = ["webapp", "extension", "server", "tooling"];

/** How many unnamed paths the log lists. */
const LISTED_PATHS = 20;

// `matchesGlob` gives a leading dot a special meaning, so a control character stands in for it. The dot is not just
// removed: `.github/**` does not select `github/`.
const plainDots = (value: string) => value.replaceAll(/(?<=^|\/)\./gu, "\u0001");

/** Whether a glob selects the file. As for the formatter and CI's path filters, `*` also matches a leading dot. */
export const matchesAny = (file: string, globs: readonly string[]): boolean =>
	globs.some((glob) => path.posix.matchesGlob(plainDots(file), plainDots(glob)));

/** The globs of each path filter in `cicd.yml`: a name with 12 spaces, then one quoted glob a line with 14.
 * The kinds of change that a glob selects can stand before it. */
export function filterLines(workflow: string): Record<string, string[]> {
	const filters: Record<string, string[]> = {};
	let globs: string[] | undefined;
	for (const line of (workflow.split(/^ {10}filters: \|\n/mu)[1] ?? "").split("\n")) {
		const name = /^ {12}(?<name>[\w-]+):$/u.exec(line)?.groups?.name;
		if (name !== undefined) {
			globs = [];
			filters[name] = globs;
			continue;
		}
		const glob = /^ {14}- (?:[a-z|]+: )?'(?<glob>[^']+)'$/u.exec(line)?.groups?.glob;
		if (glob !== undefined) {
			globs?.push(glob);
		} else if (line.trim() !== "" && !/^ {12,}#/u.test(line)) {
			break;
		}
	}
	return filters;
}

/** The paths that no quality leg names. */
export function unnamedPaths(
	paths: readonly string[],
	filters: Readonly<Record<string, readonly string[]>>,
): string[] {
	const legs = qualityLegs.map((leg) => {
		const globs = filters[leg];
		if (globs === undefined || globs.length === 0) {
			throw new Error(`cicd.yml has no path filter for ${leg}`);
		}
		return {
			included: globs.filter((glob) => !glob.startsWith("!")),
			excluded: globs.filter((glob) => glob.startsWith("!")).map((glob) => glob.slice(1)),
		};
	});
	return paths.filter(
		(file) =>
			!legs.some(
				({ included, excluded }) => matchesAny(file, included) && !matchesAny(file, excluded),
			),
	);
}

function main(): void {
	const [flag, base] = process.argv.slice(2);
	if (flag !== "--from" || base === undefined || base === "") {
		throw new Error("Usage: node scripts/find-unnamed-paths.ts --from <base>");
	}
	const changed = execFileSync(
		"git",
		["diff", "--no-renames", "--name-only", "-z", "--end-of-options", `${base}...HEAD`],
		{ encoding: "utf8", maxBuffer: CAPTURE_LIMIT_BYTES },
	);
	const unnamed = unnamedPaths(
		changed.split("\0").filter(Boolean),
		filterLines(readFileSync(".github/workflows/cicd.yml", "utf8")),
	);
	for (const file of unnamed.slice(0, LISTED_PATHS)) {
		console.log(`No quality leg names ${JSON.stringify(file)}, so this run selects every leg.`);
	}
	if (unnamed.length > LISTED_PATHS) {
		console.log(`No quality leg names ${unnamed.length - LISTED_PATHS} more paths.`);
	}
	if (process.env.GITHUB_OUTPUT !== undefined) {
		appendFileSync(process.env.GITHUB_OUTPUT, `found=${unnamed.length > 0}\n`);
	}
}

if (import.meta.main) {
	main();
}
