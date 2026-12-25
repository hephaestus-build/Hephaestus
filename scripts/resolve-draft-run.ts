/**
 * Writes `legs`, the JSON list of the reusable legs that a green draft run of this exact merge commit
 * passed, so the run that `ready_for_review` starts does not repeat them, and names them with that run
 * in the summary. GitHub keeps the merge commit of the last push, so both runs check the same files with
 * the same workflow. Any doubt, such as another run of the head that did not pass, or a failed lookup
 * writes nothing, and every leg runs
 * (docs/contributor/ci-cd.mdx § Reuse of the draft run).
 */
import { appendFile } from "node:fs/promises";

import { requiredEnv } from "./lib/env.ts";
import { asArray, asRecord } from "./lib/json.ts";
import { ghApi } from "./resolve-server-build.ts";

/**
 * The legs that a draft runs in full and that read nothing of the pull request but its merge commit. A
 * leg that also reads the network or the date passes again only in the merge group. Each one names itself
 * in its own condition, and ci-contract-draft-tier.test.ts ties that condition to this list.
 * Both halves of `Webapp stories` are missing because a draft does not run them, and `Webapp Storybook build`
 * because a draft skips its browser checks. Security, Release notes, Server package and Server test classes run
 * again: advisories and the pull request can change, and the ready legs need the package and the classes.
 */
export const REUSABLE_LEGS = [
	"Build / Generated API",
	"Feedback eval gate",
	"Quality / Android",
	"Quality / Clean install",
	"Quality / Client generators",
	"Quality / Evals tests",
	"Quality / Extension",
	"Quality / Server",
	"Quality / Swift format",
	"Quality / Tooling and docs",
	"Quality / Tooling and docs tests (1 of 2)",
	"Quality / Tooling and docs tests (2 of 2)",
	"Quality / Webapp",
	"Quality / Webapp test report",
	"Quality / Webapp tests (1 of 3)",
	"Quality / Webapp tests (2 of 3)",
	"Quality / Webapp tests (3 of 3)",
	"Quality / iOS",
	"Server tests / Architecture",
	"Server tests / Unit",
	"Workflow lint",
];

/**
 * The `Changes` step that records the merge commit of a draft run. The runs API names only the head. A
 * run that skipped legs, because it reused a draft run or only renamed migrations, does not record it.
 */
export const draftRecord = (mergeCommit: string) =>
	`Record that this draft run verifies ${mergeCommit}`;

/**
 * The newest draft run of `mergeCommit`, and the reusable legs that passed in it. There is none when any
 * other pull-request run of the head did not pass at its first attempt: a leg that failed once on this
 * commit must run again.
 */
export async function resolveDraftRun(
	{
		repository,
		head,
		mergeCommit,
		currentRun,
	}: { repository: string; head: string; mergeCommit: string; currentRun: number },
	api: (path: string) => Promise<unknown>,
): Promise<{ runId: number; legs: string[] } | undefined> {
	if (!Number.isSafeInteger(currentRun) || currentRun <= 0) {
		throw new Error("Expected the ID of the current run");
	}
	for (const commit of [head, mergeCommit]) {
		if (!/^[a-f\d]{40}$/u.test(commit)) {
			throw new Error("Expected an exact commit SHA");
		}
	}
	const root = `repos/${repository}/actions`;
	const listing = asRecord(
		await api(`${root}/workflows/cicd.yml/runs?event=pull_request&head_sha=${head}&per_page=100`),
		"workflow runs",
	);
	const runs = asArray(listing.workflow_runs, "workflow runs").map((value) =>
		asRecord(value, "workflow run"),
	);
	if (listing.total_count !== runs.length) {
		throw new Error("Incomplete list of the runs of this head");
	}
	const others = runs.filter((run) => run.id !== currentRun);
	const allPassed = others.every(
		(run) =>
			run.event === "pull_request" &&
			run.status === "completed" &&
			run.conclusion === "success" &&
			run.run_attempt === 1 &&
			run.head_sha === head &&
			run.path === ".github/workflows/cicd.yml" &&
			asRecord(run.repository, "repository").full_name === repository &&
			asRecord(run.head_repository, "head repository").full_name === repository,
	);
	if (!allPassed) {
		return undefined;
	}
	for (const { id: runId } of others) {
		if (typeof runId !== "number") {
			throw new TypeError("A workflow run has no ID");
		}
		const pages = asArray(
			await api(`${root}/runs/${runId}/jobs?filter=latest&per_page=100`),
			"job pages",
		);
		const jobs = pages
			.flatMap((page) => asArray(asRecord(page, "job page").jobs, "jobs"))
			.map((job) => asRecord(job, "job"));
		const passed = (name: string) => {
			const named = jobs.filter((job) => job.name === name);
			return named.length === 1 && named[0]?.conclusion === "success" ? named[0] : undefined;
		};
		const recorded = asArray(passed("Changes")?.steps ?? [], "steps")
			.map((step) => asRecord(step, "step"))
			.some((step) => step.name === draftRecord(mergeCommit) && step.conclusion === "success");
		if (!recorded || passed("CI Status Gate") === undefined) {
			continue;
		}
		const legs = REUSABLE_LEGS.filter((leg) => passed(leg) !== undefined);
		if (legs.length > 0) {
			return { runId, legs };
		}
	}
	return undefined;
}

if (import.meta.main) {
	const repository = requiredEnv(process.env, "GITHUB_REPOSITORY");
	const mergeCommit = requiredEnv(process.env, "GITHUB_SHA");
	const draft = await resolveDraftRun(
		{
			repository,
			head: requiredEnv(process.env, "HEAD_SHA"),
			mergeCommit,
			currentRun: Number(requiredEnv(process.env, "GITHUB_RUN_ID")),
		},
		ghApi,
	);
	if (draft === undefined) {
		console.log(`No usable draft run verified ${mergeCommit}, so this run repeats every leg.`);
	} else {
		const url = `${requiredEnv(process.env, "GITHUB_SERVER_URL")}/${repository}/actions/runs/${draft.runId}`;
		// The summary first: a leg must not skip without its line there.
		await appendFile(
			requiredEnv(process.env, "GITHUB_STEP_SUMMARY"),
			[
				"## Legs reused from the draft run",
				`This run skips these legs. They passed in [draft run ${draft.runId}](${url}) on the same merge commit ${mergeCommit}.`,
				"",
				...draft.legs.map((leg) => `- ${leg}`),
				"",
			].join("\n"),
		);
		await appendFile(
			requiredEnv(process.env, "GITHUB_OUTPUT"),
			`legs=${JSON.stringify(draft.legs)}\n`,
		);
		console.log(`Reusing ${draft.legs.length} legs of ${url}`);
	}
}
