import assert from "node:assert/strict";
import { describe, test } from "node:test";

import { REUSABLE_LEGS, draftRecord, resolveDraftRun } from "./resolve-draft-run.ts";

const repository = "hephaestus-build/Hephaestus";
const head = "a".repeat(40);
const mergeCommit = "b".repeat(40);

const run = {
	id: 101,
	event: "pull_request",
	status: "completed",
	conclusion: "success",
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

/** Resolves against runs that each have one page per entry of `pages`. */
function resolve(runs: readonly { run: object; pages: readonly (readonly object[])[] }[]) {
	const requests: string[] = [];
	const result = resolveDraftRun(repository, head, mergeCommit, async (path) => {
		requests.push(path);
		if (path.includes("/workflows/")) {
			return { workflow_runs: runs.map((entry) => entry.run) };
		}
		const id = Number(/\/runs\/(?<id>\d+)\/jobs/u.exec(path)?.groups?.id);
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
					[changes(), passed("Quality / Server"), passed("Quality / Webapp stories")],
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
			`repos/${repository}/actions/workflows/cicd.yml/runs?event=pull_request&head_sha=${head}&status=success&per_page=100`,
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

	void test("every mismatch of the run rejects it before its jobs are read", async () => {
		for (const change of [
			{ event: "merge_group" },
			{ status: "in_progress" },
			{ conclusion: "failure" },
			{ conclusion: "cancelled" },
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
		await assert.rejects(
			resolveDraftRun(repository, head, mergeCommit, async () => ({ message: "Not Found" })),
		);
		await assert.rejects(resolveDraftRun(repository, head, "refs/pull/1/merge", async () => ({})));
	});

	void test("no leg name holds a quote, which separates the names in the conditions", () => {
		assert.deepEqual(
			REUSABLE_LEGS.filter((leg) => /["'\\]/u.test(leg)),
			[],
		);
		assert.equal(new Set(REUSABLE_LEGS).size, REUSABLE_LEGS.length);
	});
});
