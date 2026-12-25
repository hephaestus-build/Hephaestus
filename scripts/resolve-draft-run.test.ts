import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { describe, test } from "node:test";
import { fileURLToPath } from "node:url";

import { REUSABLE_LEGS, draftRecord, resolveDraftRun } from "./resolve-draft-run.ts";

const repository = "hephaestus-build/Hephaestus";
const head = "a".repeat(40);
const mergeCommit = "b".repeat(40);
const currentRun = 900;
const request = { repository, head, mergeCommit, currentRun };

const run = {
	id: 101,
	event: "pull_request",
	status: "completed",
	conclusion: "success",
	run_attempt: 1,
	head_sha: head,
	path: ".github/workflows/cicd.yml",
	repository: { full_name: repository },
	head_repository: { full_name: repository },
};
const changes = (record = draftRecord(mergeCommit), conclusion = "success") => ({
	name: "Changes",
	conclusion: "success",
	steps: [{ name: record, conclusion }],
});
const passed = (name: string) => ({ name, conclusion: "success" });
const green = [changes(), passed("Quality / Server"), passed("CI Status Gate")];

const listing = (runs: readonly object[]) => ({ total_count: runs.length, workflow_runs: runs });

const noRuns = async () => listing([]);

/** Resolves against runs that each have one page per entry of `pages`. */
function resolve(runs: readonly { run: object; pages: readonly (readonly object[])[] }[]) {
	const requests: string[] = [];
	const result = resolveDraftRun(request, async (route) => {
		requests.push(route);
		if (route.includes("/workflows/")) {
			// GitHub lists the run that asks as well, before it has a conclusion.
			const self = { ...run, id: currentRun, status: "in_progress", conclusion: null };
			return listing([self, ...runs.map((entry) => entry.run)]);
		}
		const id = Number(/\/runs\/(?<id>\d+)\/jobs/u.exec(route)?.groups?.id);
		const entry = runs.find((candidate) => "id" in candidate.run && candidate.run.id === id);
		assert.ok(entry !== undefined);
		return entry.pages.map((jobs) => ({ jobs }));
	});
	return { result, requests };
}

/** What one draft run of this merge commit offers when it holds `jobs` besides `Changes`. */
const reuse = async (...jobs: object[]) => {
	const { result } = resolve([{ run, pages: [[changes(), ...jobs]] }]);
	return result;
};

void describe("resolve-draft-run", () => {
	void test("names the reusable legs that the green draft run of this merge commit passed", async () => {
		const { result, requests } = resolve([
			{
				run,
				pages: [
					[changes(), passed("Quality / Server"), passed("Quality / Webapp Storybook build")],
					[
						passed("Security / Dependencies, secrets and policy"),
						passed("Server tests / Unit"),
						{ name: "Quality / Android", conclusion: "skipped" },
						passed("CI Status Gate"),
					],
				],
			},
		]);
		assert.deepEqual(await result, {
			runId: 101,
			legs: ["Quality / Server", "Server tests / Unit"],
		});
		assert.deepEqual(requests, [
			`repos/${repository}/actions/workflows/cicd.yml/runs?event=pull_request&head_sha=${head}&per_page=100`,
			`repos/${repository}/actions/runs/101/jobs?filter=latest&per_page=100`,
		]);
	});

	void test("a run of another merge commit, or one that recorded none, is no source", async () => {
		for (const job of [
			changes(draftRecord("c".repeat(40))),
			// The step is skipped in a ready run, in a rename-only run and in a run that reused legs.
			changes(draftRecord(mergeCommit), "skipped"),
			{ name: "Changes", conclusion: "success" },
		]) {
			assert.equal(await resolve([{ run, pages: [[job, ...green.slice(1)]] }]).result, undefined);
		}
	});

	void test("an older draft run still counts when a newer run is no source", async () => {
		const { result } = resolve([
			{ run: { ...run, id: 103 }, pages: [[changes("other"), ...green.slice(1)]] },
			{ run, pages: [green] },
		]);
		assert.deepEqual(await result, { runId: 101, legs: ["Quality / Server"] });
	});

	// A leg that failed in one of them must run again, whichever run came first.
	void test("another run of the head that did not pass stops the reuse", async () => {
		const source = { run, pages: [green] };
		for (const change of [
			{ conclusion: "failure" },
			{ conclusion: "cancelled" },
			{ status: "in_progress", conclusion: null },
			{ run_attempt: 2 },
		]) {
			for (const id of [99, 103, currentRun + 1]) {
				const other = { run: { ...run, ...change, id }, pages: [green] };
				const runs = id > run.id ? [other, source] : [source, other];
				const label = JSON.stringify({ ...change, id });
				assert.equal(await resolve(runs).result, undefined, label);
			}
		}
	});

	void test("every mismatch of the run stops the reuse before any jobs are read", async () => {
		for (const change of [
			{ event: "merge_group" },
			{ status: "in_progress" },
			{ conclusion: "failure" },
			{ conclusion: "cancelled" },
			{ run_attempt: 2 },
			{ head_sha: "c".repeat(40) },
			{ path: ".github/workflows/nightly.yml" },
			{ repository: { full_name: "other/Hephaestus" } },
			{ head_repository: { full_name: "contributor/Hephaestus" } },
		]) {
			const { result, requests } = resolve([{ run: { ...run, ...change }, pages: [green] }]);
			assert.equal(await result, undefined, JSON.stringify(change));
			assert.equal(requests.length, 1, JSON.stringify(change));
		}
	});

	void test("a missing gate, a failed leg or a leg that is listed twice is not reused", async () => {
		assert.equal(await reuse(passed("Quality / Server")), undefined);
		assert.equal(
			await reuse({ name: "Quality / Server", conclusion: "failure" }, passed("CI Status Gate")),
			undefined,
		);
		assert.equal(
			await reuse(passed("Quality / Server"), passed("Quality / Server"), passed("CI Status Gate")),
			undefined,
		);
	});

	void test("a failed or malformed lookup throws, so the step writes no leg", async () => {
		await assert.rejects(resolveDraftRun(request, async () => ({ message: "Not Found" })));
		// A second page could hold a failed run.
		await assert.rejects(
			resolveDraftRun(request, async (route) =>
				route.includes("/workflows/")
					? { total_count: 101, workflow_runs: [run] }
					: [{ jobs: green }],
			),
		);
		assert.equal(await resolveDraftRun(request, noRuns), undefined);
		await assert.rejects(resolveDraftRun({ ...request, mergeCommit: "refs/pull/1/merge" }, noRuns));
		await assert.rejects(resolveDraftRun({ ...request, currentRun: Number.NaN }, noRuns));
	});

	// A leg must not skip without its line in the run summary.
	void test(
		"the script names each reused leg and its draft run in the summary",
		{ skip: process.platform === "win32" },
		(context) => {
			const directory = mkdtempSync(path.join(tmpdir(), "resolve-draft-run-"));
			context.after(() => {
				rmSync(directory, { recursive: true, force: true });
			});
			writeFileSync(
				path.join(directory, "gh"),
				[
					"#!/usr/bin/env node",
					"const jobs = process.argv[3].includes('/jobs?');",
					"console.log(jobs ? process.env.JOBS : process.env.RUNS);",
				].join("\n"),
				{ mode: 0o755 },
			);
			const runScript = (name: string, runs: readonly object[], overrides = {}) => {
				const summary = path.join(directory, `${name}-summary`);
				const output = path.join(directory, `${name}-output`);
				writeFileSync(output, "");
				const { status } = spawnSync(
					process.execPath,
					[fileURLToPath(new URL("resolve-draft-run.ts", import.meta.url))],
					{
						encoding: "utf8",
						env: {
							PATH: `${directory}${path.delimiter}${process.env.PATH ?? ""}`,
							JOBS: JSON.stringify([{ jobs: green }]),
							RUNS: JSON.stringify(listing(runs)),
							GITHUB_REPOSITORY: repository,
							GITHUB_RUN_ID: String(currentRun),
							GITHUB_SERVER_URL: "https://github.com",
							GITHUB_SHA: mergeCommit,
							GITHUB_OUTPUT: output,
							GITHUB_STEP_SUMMARY: summary,
							HEAD_SHA: head,
							...overrides,
						},
					},
				);
				return { status, summary, output: readFileSync(output, "utf8") };
			};
			// The listing holds the current run, as GitHub's does.
			const self = { ...run, id: currentRun, status: "in_progress", conclusion: null };
			const reused = runScript("reused", [self, run]);
			assert.equal(reused.status, 0);
			assert.equal(reused.output, 'legs=["Quality / Server"]\n');
			const summary = readFileSync(reused.summary, "utf8");
			assert.match(summary, /^- Quality \/ Server$/mu);
			assert.ok(
				summary.includes(`[draft run 101](https://github.com/${repository}/actions/runs/101)`),
			);

			const none = runScript("none", []);
			assert.deepEqual([none.status, none.output], [0, ""]);
			// The summary path is a directory, so the write fails.
			const unwritten = runScript("unwritten", [run], { GITHUB_STEP_SUMMARY: directory });
			assert.notEqual(unwritten.status, 0);
			assert.equal(unwritten.output, "", "no leg skips without its line");
		},
	);

	void test("no leg name holds a quote, which separates the names in the conditions", () => {
		assert.deepEqual(
			REUSABLE_LEGS.filter((leg) => /["'\\]/u.test(leg)),
			[],
		);
		assert.equal(new Set(REUSABLE_LEGS).size, REUSABLE_LEGS.length);
	});
});
