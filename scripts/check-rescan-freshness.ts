/**
 * Opens one issue when the deployed image rescan has not passed for 36 hours, and closes it when a rescan
 * passes again.
 *
 * A failed rescan reports itself. A rescan that never starts does not: GitHub can drop a scheduled run, and
 * a workflow change can stop the schedule. The deployed rescan is the daily check of what the hosts run, so
 * its silence must alert like its failure does. This runs from another schedule and reads the run history.
 * It cannot see an outage that stops every workflow of the repository.
 */
import { createHash } from "node:crypto";

import { requiredEnv } from "./lib/env.ts";
import { asArray, asRecord, asString, parseJson } from "./lib/json.ts";
import { output, run } from "./lib/process.ts";
import {
	applyPlan,
	type IssuePlan,
	markerFingerprint,
	type TrackingIssue,
	workflowIssues,
} from "./report-vulnerability-drift.ts";

export const STALE_MARKER = "hephaestus:deployed-rescan-stale";
export const STALE_TITLE = "The deployed image rescan has not passed in 36 hours";
export const MAX_AGE_HOURS = 36;
/** The `deployed` job of `.github/workflows/rescan-images.yml`. */
export const DEPLOYED_JOB = "Rescan what the hosts run";

export interface FreshnessContext {
	readonly checkedAt: Date;
	/** When the deployed job last passed on the default branch, if any run in the history did. */
	readonly lastPassed?: Date;
	readonly runsUrl: string;
}

const stamp = (date: Date) => date.toISOString().replace(/\.\d+Z$/u, "Z");

export function planFreshness(
	open: readonly TrackingIssue[],
	context: FreshnessContext,
): IssuePlan {
	const tracked = open
		.filter((issue) => markerFingerprint(issue.body, STALE_MARKER) !== undefined)
		.toSorted((left, right) => left.number - right.number);
	const { lastPassed } = context;
	const stale =
		lastPassed === undefined ||
		context.checkedAt.getTime() - lastPassed.getTime() > MAX_AGE_HOURS * 3_600_000;
	if (!stale) {
		return tracked.length === 0
			? { kind: "none" }
			: {
					comment: `The deployed rescan passed at ${stamp(lastPassed)}.`,
					issues: tracked.map((issue) => issue.number),
					kind: "close",
				};
	}
	const [current] = tracked;
	if (current !== undefined) {
		return { issue: current.number, kind: "unchanged" };
	}
	const since = lastPassed === undefined ? "in the run history" : `since ${stamp(lastPassed)}`;
	const fingerprint = createHash("sha256")
		.update(lastPassed === undefined ? "never" : stamp(lastPassed))
		.digest("hex")
		.slice(0, 16);
	return {
		body: [
			`<!-- ${STALE_MARKER} ${fingerprint} -->`,
			"",
			`@hephaestus-build/maintainer: the \`deployed\` job of **Security / Rescan images** has not passed ${since}. Checked at ${stamp(context.checkedAt)}.`,
			"",
			`Until it passes, nothing checks what staging and production run against new advisories. Read [the recent runs](${context.runsUrl}): a missing run means the schedule did not start, so dispatch the workflow on \`main\`. A failed run has its own issue.`,
			"",
			"Maintained by the `rescan-freshness` job of `.github/workflows/jvm-watch.yml`. It closes this issue when the deployed job passes again. Keep the HTML comment on the first line.",
			"",
		].join("\n"),
		kind: "create",
		title: STALE_TITLE,
	};
}

/** The completion time of the newest passed deployed job in the given runs, newest run first. */
async function readLastPassed(repository: string): Promise<Date | undefined> {
	const runs = asArray(
		asRecord(
			parseJson(
				await output("gh", [
					"api",
					`repos/${repository}/actions/workflows/rescan-images.yml/runs?branch=main&status=completed&per_page=20`,
				]),
			),
			"workflow runs",
		).workflow_runs,
		"workflow_runs",
	);
	for (const value of runs) {
		const { id } = asRecord(value, "workflow run");
		const jobs = asArray(
			asRecord(
				parseJson(
					await output("gh", ["api", `repos/${repository}/actions/runs/${String(id)}/jobs`]),
				),
				"jobs",
			).jobs,
			"jobs",
		).map((job) => asRecord(job, "job"));
		const deployed = jobs.find((job) => job.name === DEPLOYED_JOB);
		if (deployed?.conclusion === "success") {
			return new Date(asString(deployed.completed_at, "completed_at"));
		}
	}
	return undefined;
}

if (import.meta.main) {
	const repository = requiredEnv(process.env, "GITHUB_REPOSITORY");
	const server = process.env.GITHUB_SERVER_URL ?? "https://github.com";
	const passed = await readLastPassed(repository);
	const open = workflowIssues(
		parseJson(
			await output("gh", [
				"issue",
				"list",
				"--repo",
				repository,
				"--state",
				"open",
				"--json",
				"author,body,number",
				"--limit",
				"500",
			]),
		),
	);
	const plan = planFreshness(open, {
		checkedAt: new Date(),
		...(passed === undefined ? {} : { lastPassed: passed }),
		runsUrl: `${server}/${repository}/actions/workflows/rescan-images.yml?query=branch%3Amain`,
	});
	process.stdout.write(
		`${await applyPlan(plan, async (args) => run("gh", [...args, "--repo", repository]))}\n`,
	);
}
