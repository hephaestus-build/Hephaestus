import { spawnSync } from "node:child_process";

import { CAPTURE_LIMIT_BYTES } from "./process.ts";

/** One change that the bundle budget judges: the bundle at `after` against the bundle at `before`. */
export interface BundleChange {
	before: string;
	after: string;
}

/**
 * The changes that one run judges, each against the commit just before it, with its own tolerance and
 * accepted growth. A pull request is one change against `base`, its merge base.
 *
 * A merge group judges each pull request that it would merge: a passing group also merges the entries
 * ahead of it, so `base` is where the group leaves main (#4541). Each first-parent commit from there
 * to HEAD is one queue entry. Measured as one change, the entries' growth would add up against the
 * last one. A commit that changes no bundle input builds the bundle of the commit before it, so it is
 * skipped. The last change ends at HEAD, which builds the same bundle as the last commit that changes
 * an input, so the caller reuses its own build.
 */
export function bundleChanges(
	root: string,
	base: string,
	perQueueEntry: boolean,
	inputs: readonly string[],
): BundleChange[] {
	if (!perQueueEntry) {
		return [{ before: base, after: "HEAD" }];
	}
	const git = (...args: string[]) => {
		const result = spawnSync("git", args, {
			cwd: root,
			encoding: "utf8",
			maxBuffer: CAPTURE_LIMIT_BYTES,
		});
		if (result.status === null || result.status > 1) {
			throw new Error(`git ${args.join(" ")} failed: ${result.stderr.trim()}`);
		}
		return result;
	};
	const entries = git("rev-list", "--first-parent", "--reverse", `${base}..HEAD`)
		.stdout.split("\n")
		.filter((commit) => commit !== "");
	const changes: BundleChange[] = [];
	let before = base;
	for (const entry of entries) {
		if (git("diff", "--quiet", before, entry, "--", ...inputs).status === 1) {
			changes.push({ before, after: entry });
			before = entry;
		}
	}
	const last = changes.at(-1);
	if (last !== undefined) {
		last.after = "HEAD";
	}
	return changes;
}

/**
 * The files of the web app that Git sees as renamed between the two sides of a change, old path to new,
 * relative to `webapp/`. A change that ends at HEAD includes the tracked edits that are not committed.
 */
export function bundleRenames(root: string, { before, after }: BundleChange): [string, string][] {
	const result = spawnSync(
		"git",
		[
			"diff",
			"--name-status",
			"-z",
			"--find-renames",
			// Above its limit, Git reports a renamed file as new.
			"-l0",
			"--diff-filter=R",
			"--relative=webapp",
			before,
			...(after === "HEAD" ? [] : [after]),
		],
		{ cwd: root, encoding: "utf8", maxBuffer: CAPTURE_LIMIT_BYTES },
	);
	if (result.status !== 0) {
		throw new Error(`git diff failed: ${result.stderr.trim()}`);
	}
	const fields = result.stdout.split("\0");
	const renames: [string, string][] = [];
	for (let at = 0; at + 2 < fields.length; at += 3) {
		renames.push([fields[at + 1] ?? "", fields[at + 2] ?? ""]);
	}
	return renames;
}
