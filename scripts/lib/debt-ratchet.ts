import { execFileSync } from "node:child_process";
import { readFileSync } from "node:fs";

import { environmentWithoutGitRepository } from "./git-environment.ts";
import { asArray, asRecord, asString, parseJson } from "./json.ts";
import { CAPTURE_LIMIT_BYTES } from "./process.ts";

export function baselineIds(source: string, file: string): string[] {
	const entries = asArray(parseJson(source), file).map((value, index) => {
		const entry = asRecord(value, `${file}:${index + 1}`);
		for (const key of ["id", "owner", "reason", "removeWhen"]) {
			if (asString(entry[key], `${file}:${index + 1} ${key}`).trim() === "") {
				throw new Error(`${file}:${index + 1}: ${key} must not be empty.`);
			}
		}
		return asString(entry.id, `${file}:${index + 1} id`);
	});
	if (new Set(entries).size !== entries.length) {
		throw new Error(`${file}: remove duplicate baseline entries.`);
	}
	return entries;
}

/** A debt identity cannot be replaced by an unrelated exception, even at the same count. */
export function ratchetProblems(
	actual: readonly string[],
	baseline: readonly string[],
	previous: readonly string[] | undefined,
): string[] {
	const measured = new Set(actual);
	const allowed = new Set(baseline);
	const problems = actual.filter((id) => !allowed.has(id)).map((id) => `${id}: fix new debt.`);
	for (const id of baseline) {
		if (!measured.has(id)) {
			problems.push(`${id}: debt is gone. Delete its baseline entry.`);
		}
		if (previous !== undefined && !previous.includes(id)) {
			problems.push(`${id}: baseline growth is forbidden. Fix the debt and delete this entry.`);
		}
	}
	return problems;
}

/**
 * The commit that a debt list is compared with. `PR_BASE_SHA` names it exactly. Without it, the base is where the
 * branch left main: the tip of main can have fewer entries, and the branch did not add the ones that main removed.
 */
export function debtBase(label: string, cwd: string): string {
	const git = (...args: string[]) =>
		execFileSync("git", args, {
			cwd,
			encoding: "utf8",
			env: environmentWithoutGitRepository(),
			maxBuffer: CAPTURE_LIMIT_BYTES,
		}).trim();
	const configured = process.env.PR_BASE_SHA;
	const isConfigured = configured !== undefined && configured !== "";
	// Fail closed when the base is unavailable, including a shallow CI checkout.
	try {
		return isConfigured
			? git("rev-parse", "--verify", "--end-of-options", `${configured}^{commit}`)
			: git("merge-base", "HEAD", "origin/main");
	} catch (error) {
		throw new Error(
			`${label}: base ${isConfigured ? configured : "origin/main"} is unavailable. Run git fetch origin main, or set PR_BASE_SHA to the checked-out base commit.`,
			{ cause: error },
		);
	}
}

/** A debt list as the debt base has it, or `undefined` where the base has no such file yet. */
export function baseSource(file: string, cwd: string): string | undefined {
	const options = {
		cwd,
		encoding: "utf8",
		env: environmentWithoutGitRepository(),
		maxBuffer: CAPTURE_LIMIT_BYTES,
	} as const;
	const revision = debtBase(file, cwd);
	const exists = execFileSync(
		"git",
		["ls-tree", "--name-only", revision, "--", file],
		options,
	).trim();
	return exists === "" ? undefined : execFileSync("git", ["show", `${revision}:${file}`], options);
}

/** The first PR establishes a baseline. Later PRs may only remove identities from it. `rewrite` reads the base's list as a move leaves it. */
export function checkDebtRatchet(
	actual: readonly string[],
	file: string,
	cwd: string,
	rewrite = (source: string) => source,
): void {
	const base = baseSource(file, cwd);
	const previous = base === undefined ? undefined : baselineIds(rewrite(base), file);
	const baseline = baselineIds(readFileSync(`${cwd}/${file}`, "utf8"), file);
	const problems = ratchetProblems(actual, baseline, previous);
	if (problems.length > 0) {
		throw new Error(`${file}:\n${problems.join("\n")}`);
	}
	console.log(`${file}: ${actual.length} debt entries; no growth.`);
}
