import assert from "node:assert/strict";
import { glob, readFile } from "node:fs/promises";
import { test } from "node:test";

import { parse } from "yaml";

import { expandExpressions } from "./ci-contract-support.ts";
import { asArray, asRecord, asString } from "./lib/json.ts";
import { CHECKS, type GitHub } from "./lib/status-faults.ts";
import { MARKER, updateStatus } from "./main-status.ts";

const REPOSITORY = "https://github.com/owner/repo";
const START = Date.parse("2026-12-02T00:00:00Z");
const at = (minute: number) => new Date(START + minute * 60_000).toISOString();
const text = (value: unknown) => asString(value, "text");

const SERVER = "Quality / Server";
/** The jobs of a run, with their conclusions. */
type Jobs = Record<string, string>;
const PASS: Jobs = { [SERVER]: "SUCCESS" };
const FAIL: Jobs = { [SERVER]: "FAILURE" };

interface FakeAttempt {
	conclusion: string | null;
	readonly run_started_at: string;
	readonly jobs: { name: string; conclusion: string; html_url: string }[];
}

interface FakeRun {
	readonly display_title: string;
	readonly event: string;
	readonly created_at: string;
	readonly head_branch: string;
	readonly check_suite_node_id: string;
	readonly head_sha: string;
	readonly html_url: string;
	/** The oldest attempt comes first. */
	readonly attempts: FakeAttempt[];
}

interface Report {
	event?: string;
	title?: string;
	branch?: string;
	head?: string;
	jobs?: Jobs;
}

/** GitHub lists a run with the conclusion of its newest attempt and the time of its first. */
const listed = ({ attempts, ...run }: FakeRun) => ({
	...run,
	run_attempt: attempts.length,
	conclusion: attempts.at(-1)?.conclusion ?? null,
});

/** Just enough of GitHub: the runs of CI/CD, the other checks, and the issues. */
class FakeGitHub implements GitHub {
	minute = 0;
	requests = 0;
	readonly issues: Record<string, unknown>[] = [];
	readonly comments: string[] = [];
	readonly checks = new Map<string, FakeRun[]>();
	/** The deployments to each environment. One that a test does not mention has a deployment that passed. */
	readonly deployments = new Map<string, object[] | null>();
	/** The environment for which GitHub refuses the answer. */
	refused = "";
	/** The listings that GitHub refuses. */
	down = /^$/u;
	/** Workflows about which GitHub answers `null`. */
	readonly unknown = new Set<string>();
	readonly #runs = new Map<string, FakeRun>();
	readonly #commits: { sha: string; commit: object }[] = [];
	#next = 1000;

	/** Changes reach `main` in one push, which starts a run there. */
	push(
		jobs: Jobs = PASS,
		conclusion?: string | null,
		changes: readonly string[] = ["feat: a change (#1)"],
	) {
		const failed = Object.values(jobs).includes("FAILURE") ? "failure" : "success";
		for (const title of changes) {
			this.#next += 1;
			const message = `${title}\n\nThe reason.\n\nCo-authored-by: A Person <person@example.com>`;
			this.#commits.unshift({ sha: `sha${this.#next}`, commit: { message } });
		}
		return this.check("cicd.yml", conclusion === undefined ? failed : conclusion, {
			event: "push",
			head: `sha${this.#next}`,
			jobs,
		});
	}

	#start(conclusion: string | null, options: Report = {}) {
		this.#next += 1;
		const id = String(this.#next);
		const run: FakeRun = {
			display_title: options.title ?? "A check",
			event: options.event ?? "schedule",
			created_at: at(this.minute),
			head_branch: options.branch ?? "main",
			check_suite_node_id: id,
			head_sha: options.head ?? "",
			html_url: `${REPOSITORY}/actions/runs/${id}`,
			attempts: [],
		};
		this.attempt(run, options.jobs ?? {}, conclusion);
		this.#runs.set(id, run);
		return run;
	}

	/** A new attempt of a run. GitHub keeps the attempts before, and copies the jobs that passed and do not run again. */
	attempt(run: FakeRun, jobs: Jobs, conclusion: string | null) {
		const added = Object.entries(jobs).map(([name, result]) => {
			this.#next += 1;
			return { name, conclusion: result, html_url: `${run.html_url}/job/${this.#next}` };
		});
		const copied = (run.attempts.at(-1)?.jobs ?? []).filter(
			(job) => job.conclusion === "SUCCESS" && jobs[job.name] === undefined,
		);
		run.attempts.push({
			conclusion,
			run_started_at: at(this.minute),
			jobs: [...copied, ...added],
		});
	}

	/** A run of a workflow. */
	check(file: string, conclusion: string | null, options: Report = {}) {
		const run = this.#start(conclusion, options);
		this.checks.set(file, [run, ...(this.checks.get(file) ?? [])]);
		return run;
	}

	/** A check that a test does not mention reports all the time. */
	#runsOf(file: string) {
		return this.checks.get(file) ?? (file === "cicd.yml" ? [] : [this.#start("success")]);
	}

	deploy(environment: string, state: string | null) {
		this.#next += 1;
		const logUrl = `${REPOSITORY}/actions/runs/${this.#next}`;
		const latestStatus = state === null ? null : { state, logUrl };
		const before = this.deployments.get(environment) ?? [];
		this.deployments.set(environment, [{ createdAt: at(this.minute), latestStatus }, ...before]);
	}

	async get(path: string): Promise<unknown> {
		this.requests += 1;
		if (this.down.test(path)) {
			throw new Error("gh: Server Error (HTTP 502)");
		}
		const [place = "", search = ""] = path.split("?");
		const filter = new URLSearchParams(search);
		const size = Number(filter.get("per_page"));
		const from = (Number(filter.get("page") ?? 1) - 1) * size;
		const { id = "", number = "" } =
			/^actions\/runs\/(?<id>\d+)\/attempts\/(?<number>\d+)/u.exec(place)?.groups ?? {};
		if (id !== "") {
			const attempt = this.#runs.get(id)?.attempts[Number(number) - 1];
			assert.ok(attempt);
			// REST writes a conclusion in small letters, and GraphQL in capitals.
			const small = attempt.jobs.map((job) => ({
				...job,
				conclusion: job.conclusion.toLowerCase(),
			}));
			return place.endsWith("/jobs") ? { jobs: small.slice(from, from + size) } : attempt;
		}
		if (path.startsWith("issues?")) {
			assert.equal(filter.get("creator"), "github-actions[bot]", "anybody can write the marker");
			return this.issues.slice(from, from + size);
		}
		if (place === "commits") {
			const head = this.#commits.findIndex(({ sha }) => sha === filter.get("sha"));
			assert.notEqual(head, -1);
			return this.#commits.slice(head, head + size);
		}
		const file = /^actions\/workflows\/(?<file>[^/]+)\/runs$/u.exec(place)?.groups?.file ?? "";
		const created = filter.get("created") ?? "";
		const event = filter.get("event");
		const status = filter.get("status");
		const runs = this.#runsOf(file)
			.map(listed)
			.filter(
				(run) =>
					(created.startsWith(">=")
						? Date.parse(run.created_at) >= Date.parse(created.slice(2))
						: run.created_at.startsWith(created)) &&
					(event === null || run.event === event) &&
					(status === null || run.conclusion === status) &&
					run.head_branch === filter.get("branch"),
			);
		// GitHub gives no more than this, and an empty page after it.
		return { workflow_runs: runs.slice(0, 1000).slice(from, from + size) };
	}

	async query(query: string, variables: object = {}): Promise<unknown> {
		this.requests += 1;
		const { suites } = asRecord(variables, "variables");
		if (suites !== undefined) {
			const ids = asArray(suites, "suites").map(text);
			assert.ok(ids.length > 0 && ids.length <= 50);
			return { data: { nodes: ids.map((id) => this.#suite(query, id)) } };
		}
		const { environment, first } =
			/deployments\(first: (?<first>\d+), environments: \["(?<environment>\w+)"\]/u.exec(query)
				?.groups ?? {};
		if (environment !== undefined) {
			return { data: { resource: { deployments: this.#deployed(environment, Number(first)) } } };
		}
		const files = query.matchAll(/c(?<index>\d+): resource\(url: "[^"]*\/(?<file>[^/"]+)"\)/gu);
		return {
			data: Object.fromEntries(
				[...files].map(({ groups: { index = "", file = "" } = {} }) => [
					`c${index}`,
					this.unknown.has(file) ? null : this.#resource(file),
				]),
			),
		};
	}

	#deployed(environment: string, first: number) {
		if (this.refused === environment) {
			throw new Error("gh: Resource not accessible by integration");
		}
		if (!this.deployments.has(environment)) {
			this.deploy(environment, "SUCCESS");
		}
		const nodes = this.deployments.get(environment)?.slice(0, first);
		return nodes === undefined ? null : { nodes };
	}

	#resource(file: string) {
		const nodes = this.#runsOf(file)
			.slice(0, 50)
			.map(listed)
			.map((run) => ({
				event: run.event,
				displayTitle: run.display_title,
				createdAt: run.created_at,
				url: run.html_url,
				runAttempt: run.run_attempt,
				checkSuite: {
					id: run.check_suite_node_id,
					conclusion: run.conclusion?.toUpperCase() ?? null,
					branch: { name: run.head_branch },
				},
			}));
		return { name: `Check ${file}`, createdAt: at(0), runs: { nodes } };
	}

	/** The newest attempt of each job. GitHub chooses it before it compares the conclusion. */
	#suite(query: string, id: string) {
		const jobs = new Map(
			this.#runs.get(id)?.attempts.flatMap((attempt) => attempt.jobs.map((job) => [job.name, job])),
		);
		const wanted = /checkType: LATEST, conclusions: \[(?<wanted>[^\]]*)\]/u.exec(query)?.groups
			?.wanted;
		const nodes = [...jobs.values()]
			.filter(({ conclusion }) => wanted?.split(", ").includes(conclusion) === true)
			.map(({ html_url: detailsUrl, ...job }) => ({ ...job, detailsUrl }))
			.slice(0, 100);
		return { checkRuns: { nodes } };
	}

	async send(method: string, path: string, body: object): Promise<unknown> {
		if (path === "issues") {
			this.issues.unshift({ number: 7, state: "open", ...body });
		} else if (path === "issues/7/comments") {
			this.comments.push(text(asRecord(body, "comment").body));
		} else {
			assert.equal(`${method} ${path}`, "PATCH issues/7");
			Object.assign(this.issue, body);
		}
		return this.issue;
	}

	get issue() {
		return this.issues.find(({ number }) => number === 7) ?? {};
	}

	get title() {
		return this.issue.title;
	}

	get lastComment() {
		return this.comments.at(-1) ?? "";
	}

	/** Runs the writer at a minute, and returns the visible text of the issue. */
	async write(minute: number, drill = false) {
		this.minute = Math.max(this.minute, minute);
		await updateStatus(this, REPOSITORY, START + minute * 60_000, drill);
		const body = text(this.issue.body);
		assert.ok(body.startsWith(`${MARKER}\n`));
		return body.slice(MARKER.length).replace(/\n<!-- memory [\w+/=]+ -->$/u, "");
	}
}

const faultsIn = (body: string): string[] => body.match(/^### .*$/gmu) ?? [];

void test("a job that fails on main is a fault until a later push passes it", async () => {
	const github = new FakeGitHub();
	github.push();
	await github.write(5);
	assert.equal(github.title, "Main is healthy");
	assert.deepEqual(github.comments, []);
	github.minute = 10;
	const failed = github.push(FAIL);
	github.minute = 20;
	github.push(FAIL);
	const body = await github.write(25);
	assert.equal(github.title, "Main is broken");
	assert.match(body, /### `Quality \/ Server`\n\n- \*\*What:\*\* This job fails on `main`\./u);
	assert.match(body, /\*\*Since:\*\* 2026-12-02 00:10 UTC/u, "the first of the two failures");
	assert.match(
		body,
		/\*\*Link:\*\* https:\/\/github\.com\/owner\/repo\/actions\/runs\/\d+\/job\/\d+/u,
	);
	for (const shown of [body, github.lastComment]) {
		assert.match(
			shown,
			/Do not start new work[^\n]*Open the link\.[^\n]*repair it or revert it\./u,
		);
	}
	assert.match(github.lastComment, /^@hephaestus-build\/maintainer \*\*Main is broken\.\*\*/u);
	// A push that skips or cancels the job proves nothing, and neither does another job.
	github.minute = 30;
	github.push({ [SERVER]: "SKIPPED", Other: "SUCCESS" });
	github.minute = 32;
	github.push({ [SERVER]: "CANCELLED" }, "cancelled");
	// An older run that passes again tested an older commit.
	github.attempt(failed, PASS, "success");
	await github.write(35);
	assert.equal(github.title, "Main is broken");
	assert.equal(github.comments.length, 1, "no news");
	github.minute = 40;
	github.push();
	assert.doesNotMatch(await github.write(45), /Quality/u);
	assert.equal(github.title, "Main is healthy");
	assert.equal(
		github.lastComment,
		"**Main is healthy.**\n\n`Quality / Server` is no longer reported.",
	);
});

void test("a run that starts again keeps its last finished result until the new attempt ends", async () => {
	const github = new FakeGitHub();
	const run = github.push(FAIL);
	await github.write(5);
	for (const [result, conclusion] of [
		["IN_PROGRESS", null],
		["CANCELLED", "cancelled"],
		["SUCCESS", "cancelled"],
		["SUCCESS", null],
	] as const) {
		github.attempt(run, { [SERVER]: result }, conclusion);
		await github.write(github.minute + 5);
		assert.equal(github.title, "Main is broken", `${result} ${String(conclusion)}`);
	}
	assert.equal(github.comments.length, 1);
	github.minute += 1;
	github.attempt(run, PASS, "success");
	await github.write(github.minute + 1);
	assert.equal(github.title, "Main is healthy");
	assert.equal(github.comments.length, 2);
	// The new attempt can pass one job and fail another one.
	const other = github.push({ ...FAIL, Other: "FAILURE" });
	github.attempt(other, { ...PASS, Other: "FAILURE" }, "failure");
	assert.deepEqual(faultsIn(await github.write(60)), ["### `Other`"]);
	// The first attempt counts for the jobs that ended, also when somebody cancelled the rest.
	const early = new FakeGitHub();
	const cancelled = early.push(FAIL, "cancelled");
	early.attempt(cancelled, { [SERVER]: "IN_PROGRESS" }, null);
	assert.deepEqual(faultsIn(await early.write(5)), ["### `Quality / Server`"]);
	// A later push that passes a job and is then cancelled in a new attempt keeps what it said first.
	const later = github.push({ Other: "CANCELLED", "Pull request": "FAILURE" });
	github.attempt(later, { Other: "SUCCESS", "Pull request": "SUCCESS" }, "cancelled");
	assert.deepEqual(faultsIn(await github.write(65)), ["### `Pull request`", "### `Other`"]);
});

void test("a new attempt ends a failure only when it passed, also behind many pushes", async () => {
	const github = new FakeGitHub();
	const run = github.push({ ...FAIL, Other: "FAILURE" });
	const alone = github.push({ "CI Status Gate": "FAILURE" }, "failure");
	for (let push = 0; push < 130; push += 1) {
		github.push({ Unrelated: "SUCCESS" }, "cancelled");
	}
	const names = ["### `Quality / Server`", "### `Other`", "### `CI/CD`"].toSorted();
	const shown = async (minute: number) => faultsIn(await github.write(minute)).toSorted();
	assert.deepEqual(await shown(5), names);
	github.attempt(run, { ...PASS, Other: "IN_PROGRESS" }, null);
	github.attempt(alone, { "CI Status Gate": "IN_PROGRESS" }, null);
	assert.deepEqual(await shown(10), names, "nothing ended yet");
	github.attempt(run, { Other: "CANCELLED" }, "cancelled");
	github.attempt(alone, { "CI Status Gate": "CANCELLED" }, "cancelled");
	assert.deepEqual(await shown(15), names);
	assert.equal(github.comments.length, 1);
	github.attempt(run, { Other: "SUCCESS" }, "success");
	github.attempt(alone, { "CI Status Gate": "SUCCESS" }, "success");
	await github.write(25);
	assert.equal(github.title, "Main is healthy");
});

void test("a new attempt that passes and skips the failed job does not end its failure", async () => {
	const github = new FakeGitHub();
	const run = github.push({ ...FAIL, Other: "FAILURE" });
	github.attempt(run, { [SERVER]: "SKIPPED", Other: "SUCCESS" }, "success");
	assert.deepEqual(faultsIn(await github.write(5)), ["### `Quality / Server`"]);
	github.push();
	await github.write(10);
	assert.equal(github.title, "Main is healthy");
});

void test("the failure of a run with more than a hundred jobs is found", async () => {
	const jobs = Object.fromEntries(
		Array.from({ length: 130 }, (_, job) => [`Job ${job}`, "SUCCESS"]),
	);
	const github = new FakeGitHub();
	github.push({ ...jobs, ...FAIL });
	assert.deepEqual(faultsIn(await github.write(5)), ["### `Quality / Server`"]);
});

void test("two weeks with more runs than GitHub lists at once hide no failure", async () => {
	const github = new FakeGitHub();
	github.push(FAIL);
	for (let push = 0; push < 1200; push += 1) {
		github.minute += 10;
		github.push({ Unrelated: "SUCCESS" });
	}
	assert.deepEqual(faultsIn(await github.write(12_100)), ["### `Quality / Server`"]);
	assert.equal(github.title, "Main is broken");
});

void test("the issue never says healthy when GitHub did not list all runs", async () => {
	for (const file of ["cicd.yml", "release.yml"]) {
		const github = new FakeGitHub();
		github.check(file, "success", { event: "push" });
		for (let run = 1; run < 999; run += 1) {
			github.check(file, "skipped", { event: "push" });
		}
		await github.write(4);
		assert.equal(github.title, "Main is healthy");
		if (file === "cicd.yml") {
			github.push({}, "skipped");
		} else {
			github.check(file, "skipped", { event: "push" });
		}
		const body = await github.write(5);
		assert.equal(github.title, "The state of main is unknown");
		assert.match(body, /## Not everything was read[^]*GitHub lists only 1000 runs of them/u);
		assert.match(body, /it cannot say that `main` is healthy/u);
		assert.doesNotMatch(await github.write(85, true), /[Dd]rill|Example/u);
		assert.equal(github.title, "The state of main is unknown", "the drill does not hide it");
		assert.deepEqual(github.comments, [], "nobody can repair it");
		if (file === "release.yml") {
			github.check(file, "failure", { event: "push" });
			assert.match(await github.write(87), /1000 runs[^]*Check release\.yml/u);
		}
		github.check("kubernetes-nightly.yml", "failure");
		await github.write(90);
		assert.equal(github.title, "Main is broken");
	}
});

void test("a read that fails is never healthy, calls nobody and ends no fault", async () => {
	const github = new FakeGitHub();
	const weekly = "scorecard.yml";
	for (const file of [weekly, "rescan-images.yml", "cache-gradle.yml"]) {
		github.check(file, "success");
	}
	github.push(FAIL);
	await github.write(5);
	github.check(weekly, "failure");
	github.check("rescan-images.yml", "failure");
	await github.write(10);
	assert.equal(github.comments.length, 2);
	// One check that cannot be read hides no other one.
	github.down = /cicd\.yml|release\.yml/u;
	const body = await github.write(15);
	assert.equal(github.title, "The state of main is unknown");
	assert.deepEqual(faultsIn(body), [
		"### `Pushes to main`",
		"### `release.yml`",
		"### `Check rescan-images.yml`",
		"### `Check scorecard.yml`",
	]);
	assert.match(body, /could not read this, so a failure can be missing/u);
	// What fails now is news for the next pass that reads everything.
	github.check("cache-gradle.yml", "failure");
	assert.match(await github.write(20), /cache-gradle/u);
	assert.equal(github.comments.length, 2);
	github.down = /^$/u;
	await github.write(25);
	assert.equal(github.title, "Main is broken");
	assert.equal(github.comments.length, 3);
	assert.match(github.lastComment, /cache-gradle/u);
	assert.doesNotMatch(github.lastComment, /no longer|Quality|rescan|scorecard/u);
	// A broken main calls also when something else was not read.
	github.push();
	github.minute = 26;
	github.check(weekly, "success");
	await github.write(30);
	github.push(FAIL);
	github.refused = "Staging";
	github.down = /^commits/u;
	assert.match(
		await github.write(35),
		/### `Quality \/ Server`[^#]*This issue could not read the changes\./u,
	);
	assert.equal(github.title, "Main is broken");
	assert.match(github.lastComment, /^@hephaestus-build\/maintainer[^]*Quality/u);
	// Also the first pass can miss something. Then the open checks count as known.
	const first = new FakeGitHub();
	first.refused = "Staging";
	first.deploy("Staging", "FAILURE");
	first.check("rescan-images.yml", "failure");
	await first.write(5);
	assert.equal(first.title, "The state of main is unknown");
	first.refused = "";
	assert.match(await first.write(10), /to Staging/u);
	assert.deepEqual(first.comments, []);
	first.unknown.add("jvm-watch.yml");
	assert.match(await first.write(15), /GitHub shows no result of this check/u);
	assert.deepEqual(first.comments, [], "it was never green");
	first.unknown.clear();
	await first.write(20);
	assert.deepEqual(first.comments, []);
	const red = new FakeGitHub();
	red.refused = "Staging";
	red.push(FAIL);
	red.unknown.add("kubernetes-nightly.yml");
	await red.write(5);
	await red.write(10);
	assert.equal(red.comments.length, 1, "it remembers that it called");
	red.unknown.clear();
	red.check("kubernetes-nightly.yml", "failure");
	await red.write(15);
	assert.equal(red.comments.length, 2, "nobody saw this one before");
});

void test("a new attempt of one job does not bring back another job that passed", async () => {
	const github = new FakeGitHub();
	github.push(FAIL);
	github.minute = 5;
	const run = github.push({ ...PASS, Other: "FAILURE" });
	github.attempt(run, { Other: "IN_PROGRESS" }, null);
	assert.deepEqual(faultsIn(await github.write(10)), ["### `Other`"]);
	github.attempt(run, { Other: "SUCCESS", "CI Status Gate": "FAILURE" }, "failure");
	assert.deepEqual(faultsIn(await github.write(15)), ["### `CI/CD`"], "now only the gate fails");
	const other = new FakeGitHub();
	const unclear = other.push(FAIL);
	other.attempt(unclear, { [SERVER]: "CANCELLED", "CI Status Gate": "FAILURE" }, "failure");
	assert.match(await other.write(20), /### `Quality \/ Server`/u, "it did not pass");
});

void test("the issue calls the team once for a job that stays red", async () => {
	for (const sameRun of [false, true]) {
		const github = new FakeGitHub();
		const run = github.push(FAIL);
		const next = (jobs: Jobs, conclusion: string) =>
			sameRun ? github.attempt(run, jobs, conclusion) : github.push(jobs, conclusion);
		await github.write(5);
		github.minute = 30;
		next(FAIL, "failure");
		assert.match(await github.write(35), /\*\*Since:\*\* 2026-12-02 00:00 UTC/u);
		github.minute = 50;
		next(PASS, "success");
		github.minute = 55;
		next(FAIL, "failure");
		assert.match(await github.write(60), /\*\*Since:\*\* 2026-12-02 00:55 UTC/u);
		await github.write(600);
		assert.equal(github.comments.length, 1, "it was red in each pass");
		next(PASS, "success");
		await github.write(605);
		next(FAIL, "failure");
		await github.write(610);
		assert.equal(github.comments.length, 3, "the last pass saw it green");
		assert.match(github.lastComment, /^@hephaestus-build\/maintainer/u);
	}
});

void test("a broken main names the changes of the push with which the job first failed", async () => {
	const github = new FakeGitHub();
	github.push(PASS, "success", ["feat: before (#1)"]);
	// Two pushes can begin at the same time.
	for (const [jobs, ...changes] of [
		[FAIL, "fix: one (#2)", `feat: ${"x".repeat(94)} (#7688)`],
		[{ ...FAIL, Other: "FAILURE" }, "docs: later (#4)"],
	] as const) {
		github.push(jobs, "failure", changes);
	}
	const body = await github.write(5);
	for (const shown of [body, github.lastComment]) {
		assert.match(
			shown,
			/### `Quality \/ Server`\n(?:\n?- [^\n]*)*\n- \*\*First failed with:\*\* `feat: x{94} \(#7688\)`, `fix: one \(#2\)`\. One of these changes can be the cause\.\n/u,
		);
		assert.match(shown, /\*\*First failed with:\*\* `docs: later \(#4\)`\n/u);
		assert.doesNotMatch(shown, /before|The reason|Person/u);
	}
	// Nobody knows where a push begins when its changes are more than a page.
	const many = new FakeGitHub();
	many.push(PASS, "success", ["feat: before (#1)"]);
	many.minute = 1;
	many.push(
		FAIL,
		"failure",
		Array.from({ length: 12 }, (_, change) => `fix: ${change} (#${change})`),
	);
	const cut = await many.write(5);
	assert.match(cut, /`fix: 2 \(#2\)`\. One of these or an older change can be the cause\./u);
	assert.doesNotMatch(cut, /`fix: 1 /u);
});

type Hide = (github: FakeGitHub, file: string) => unknown;
/** What GitHub can show when a check has no result. */
const NO_RESULT: Record<string, Hide> = {
	"unknown to GitHub": (github, file) => github.unknown.add(file),
	"empty list": () => undefined,
	"first run still going": (github, file) =>
		github.check(file, null, { jobs: { One: "IN_PROGRESS" } }),
	"first run cancelled": (github, file) =>
		github.check(file, "cancelled", { jobs: { One: "CANCELLED" } }),
};

/**
 * What a pass says when the check now has no result, passed, failed, or has no new result when its time to report
 * is over, for each thing that the last pass saw: the title, and whether it writes a comment or one that calls.
 */
const RESULTS: Record<string, Record<string, readonly string[]>> = {
	"kubernetes-nightly.yml": {
		"never seen, first pass": ["unknown", "healthy", "broken, calls", "broken, calls"],
		"never seen": ["unknown", "healthy", "broken, calls", "broken, calls"],
		green: ["unknown", "healthy", "broken, calls", "broken, calls"],
		red: ["unknown", "healthy, comments", "broken", "broken"],
		"no result": ["unknown", "healthy", "broken, calls", "broken, calls"],
		"red, then no result": ["unknown", "healthy, comments", "broken", "broken"],
	},
	"rescan-images.yml": {
		"never seen, first pass": ["healthy", "healthy", "healthy", "healthy"],
		"never seen": ["healthy", "healthy", "healthy", "healthy"],
		green: ["healthy", "healthy", "healthy, calls", "healthy, calls"],
		red: ["healthy", "healthy, comments", "healthy", "healthy"],
		"no result": ["healthy", "healthy", "healthy", "healthy"],
		"red, then no result": ["healthy", "healthy, comments", "healthy", "healthy"],
	},
};

/** Shows the state of the last pass, and returns the runs that ended until then. */
async function showBefore(github: FakeGitHub, file: string, before: string, hide: Hide) {
	if (before !== "never seen, first pass") {
		await github.write(1);
	}
	if (before === "green" || before.startsWith("red")) {
		github.check(file, "success");
		await github.write(2);
	}
	if (before.startsWith("red")) {
		github.minute = 3;
		github.check(file, "failure");
		await github.write(4);
	}
	const ended = github.checks.get(file) ?? [];
	if (before.endsWith("no result")) {
		github.checks.set(file, []);
		hide(github, file);
		await github.write(6);
		github.unknown.clear();
	}
	return ended;
}

for (const [file, rows] of Object.entries(RESULTS)) {
	void test(`each result of ${file} after each other one has its title and its comment`, async () => {
		const now = Object.entries(NO_RESULT).flatMap(([name, hide]) => [
			{ name, column: 0, hide, minute: 8 },
			// GitHub does not say since when it does not know a workflow, so its time is never over.
			{ name: `${name}, late`, column: name === "unknown to GitHub" ? 0 : 3, hide, minute: 1900 },
		]);
		const ends = ["success", "failure"].map((conclusion, index) => ({
			name: conclusion,
			column: index + 1,
			hide: (github: FakeGitHub) => github.check(file, conclusion),
			minute: 8,
		}));
		for (const [before, expected] of Object.entries(rows)) {
			for (const [hidden, hideBefore] of Object.entries(NO_RESULT)) {
				for (const { name, column, hide, minute } of [...now, ...ends]) {
					const github = new FakeGitHub();
					const ended = await showBefore(github, file, before, hideBefore);
					const comments = github.comments.length;
					github.minute = 7;
					github.checks.set(file, column === 0 ? [] : ended);
					hide(github, file);
					await github.write(minute);
					const title = /healthy|broken|unknown/u.exec(text(github.title))?.[0] ?? "";
					const isCall = github.lastComment.startsWith("@hephaestus-build/maintainer");
					const wrote = isCall ? ", calls" : ", comments";
					const comment = github.comments.length === comments ? "" : wrote;
					const row = `${before} (${hidden}), now ${name}`;
					assert.equal(`${title}${comment}`, expected[column], row);
				}
			}
		}
	});
}

void test("the first pass calls the team only for a broken main", async () => {
	const github = new FakeGitHub();
	github.check("cache-gradle.yml", "success");
	github.check("rescan-images.yml", "failure");
	assert.match(await github.write(5), /rescan-images/u);
	assert.deepEqual(github.comments, []);
	// A check that was green in the last pass calls, and the known one stays silent.
	github.check("cache-gradle.yml", "failure");
	await github.write(10);
	assert.equal(github.comments.length, 1);
	assert.match(
		github.lastComment,
		/^@hephaestus-build\/maintainer \*\*Main is healthy\.\*\*[^]*cache-gradle/u,
	);
	assert.doesNotMatch(github.lastComment, /rescan-images|Do not start new work/u);
	await github.write(12);
	assert.equal(github.comments.length, 1);
	// The end says something only to a team that was called, and it calls nobody.
	github.minute = 15;
	github.check("rescan-images.yml", "success");
	assert.doesNotMatch(await github.write(20), /rescan-images/u);
	assert.equal(github.comments.length, 1);
	github.check("cache-gradle.yml", "success");
	await github.write(25);
	assert.equal(github.comments.length, 2);
	assert.equal(
		github.lastComment,
		"**Main is healthy.**\n\n`cache-gradle.yml` is no longer reported.",
	);
	github.check("rescan-images.yml", "failure");
	await github.write(30);
	assert.match(github.lastComment, /^@hephaestus-build\/maintainer[^]*rescan-images/u);
	const broken = new FakeGitHub();
	broken.push(FAIL);
	broken.check("rescan-images.yml", "failure");
	await broken.write(5);
	assert.equal(broken.comments.length, 1);
	assert.match(broken.lastComment, /^@hephaestus-build\/maintainer/u);
	assert.doesNotMatch(broken.lastComment, /rescan-images/u);
});

void test("an old failure is found again, also when many pushes did not run the job", async () => {
	const github = new FakeGitHub();
	github.push({ ...FAIL, Other: "FAILURE" });
	for (let push = 0; push < 230; push += 1) {
		github.minute += 1;
		github.push(push === 60 ? { Other: "SUCCESS" } : { Unrelated: "SUCCESS" });
	}
	const body = await github.write(300);
	assert.equal(github.title, "Main is broken");
	assert.match(body, /Quality \/ Server/u);
	assert.match(body, /\*\*Since:\*\* 2026-12-02 00:00 UTC/u);
	assert.doesNotMatch(body, /Other/u, "it passed long ago");
	// The failure of an older week counts too, and one of an older month does not.
	assert.match(await github.write(13 * 1440), /Quality \/ Server/u);
	assert.doesNotMatch(await github.write(16 * 1440), /Quality \/ Server/u);
	// Older pages are read only for a job that did not pass since, and not before its oldest failure.
	for (const newest of [PASS, { ...FAIL, Other: "FAILURE" }]) {
		const quick = new FakeGitHub();
		quick.push(newest === PASS ? FAIL : PASS);
		for (let push = 0; push < 230; push += 1) {
			quick.minute += 1;
			quick.push(push === 229 ? newest : { Unrelated: "SUCCESS" });
		}
		quick.push({}, "cancelled");
		await quick.write(300);
		// The issues, 15 days of pushes and 2 more pages, 5 queries for the jobs of 50, all checks,
		// 2 for each of 2 crowded checks, 1 for each of 2 environments, and the changes of a failed push.
		assert.equal(quick.requests, newest === PASS ? 30 : 31);
	}
});

void test("a run that fails without a failed job is a fault too", async () => {
	const github = new FakeGitHub();
	const alone = github.push({}, "failure");
	github.minute = 3;
	github.push(FAIL);
	const both = await github.write(5);
	assert.deepEqual(faultsIn(both), ["### `Quality / Server`", "### `CI/CD`"]);
	assert.ok(both.includes(`**Link:** ${alone.html_url}\n`), "the other run failed in a job");
	assert.equal(github.title, "Main is broken");
	github.minute = 10;
	github.push({}, "cancelled");
	await github.write(15);
	assert.equal(github.title, "Main is broken");
	github.minute = 20;
	github.push();
	await github.write(25);
	assert.equal(github.title, "Main is healthy");
	github.minute = 45;
	const cancelled = github.push({ "CI Status Gate": "FAILURE" }, "cancelled");
	await github.write(50);
	assert.equal(github.title, "Main is healthy", "somebody cancelled it");
	github.attempt(cancelled, { "CI Status Gate": "FAILURE" }, "cancelled");
	await github.write(55);
	assert.equal(github.title, "Main is healthy", "and cancelled it again");
	// The job is repaired, the gate fails alone, and the third attempt is cancelled.
	const run = github.push({ ...FAIL, "CI Status Gate": "FAILURE" });
	github.attempt(run, { ...PASS, "CI Status Gate": "FAILURE" }, "failure");
	github.attempt(run, { "CI Status Gate": "CANCELLED" }, "cancelled");
	const again = await github.write(60);
	assert.deepEqual(faultsIn(again), ["### `CI/CD`"]);
	assert.match(again, /This run on `main` fails, and none of its jobs says why\./u);
});

void test("a job that only repeats the result of another job, and a check that is no job, are not named", async () => {
	const github = new FakeGitHub();
	const run = github.push({
		...FAIL,
		"CI Status Gate": "FAILURE",
		"Report coverage": "FAILURE",
	});
	run.attempts[0]?.jobs.push({
		name: "Test Results - Server",
		conclusion: "FAILURE",
		html_url: `${REPOSITORY}/runs/77`,
	});
	const body = await github.write(5);
	assert.deepEqual(faultsIn(body), ["### `Quality / Server`"]);
});

void test("another check counts by its newest finished run", async () => {
	const github = new FakeGitHub();
	const nightly = "kubernetes-nightly.yml";
	github.check(nightly, "failure", { jobs: { Older: "FAILURE" } });
	github.minute = 10;
	github.check(nightly, "timed_out", {
		jobs: { "Stories (1)": "FAILURE", "Stories (2)": "TIMED_OUT", "Stories (3)": "SUCCESS" },
	});
	github.check(nightly, "cancelled");
	github.check(nightly, null);
	const body = await github.write(20);
	assert.equal(github.title, "Main is broken", "this check tests main");
	assert.match(body, /failed in `Stories \(1\)`, `Stories \(2\)`\./u);
	assert.match(body, /\*\*Since:\*\* 2026-12-02 00:00 UTC/u);
	github.minute = 30;
	github.check(nightly, "success");
	await github.write(35);
	assert.equal(github.title, "Main is healthy");
	github.minute = 40;
	github.check(nightly, null);
	await github.write(41);
	assert.equal(github.title, "Main is healthy", "it only started");
	github.check("rescan-images.yml", "failure");
	const attention = await github.write(50);
	assert.equal(github.title, "Main is healthy", "a rescan does not test main");
	assert.match(
		attention,
		/## Checks that need attention[^]*The newest finished run of this check failed\./u,
	);
});

void test("a check that runs again stays a failure, and a first attempt says nothing before it ends", async () => {
	const github = new FakeGitHub();
	const nightly = "kubernetes-nightly.yml";
	github.check(nightly, "success");
	github.minute = 5;
	const run = github.check(nightly, "failure", { jobs: { One: "FAILURE", Two: "FAILURE" } });
	assert.match(await github.write(10), /failed in `One`, `Two`\./u);
	github.attempt(run, { One: "SUCCESS", Two: "IN_PROGRESS" }, null);
	assert.match(await github.write(15), /failed in `One`, `Two`\./u, "the last finished attempt");
	assert.equal(github.title, "Main is broken");
	github.attempt(run, { Two: "FAILURE" }, "failure");
	assert.match(await github.write(20), /failed in `Two`\./u, "the other job was repaired");
	github.attempt(run, { Two: "SUCCESS" }, "success");
	await github.write(25);
	assert.equal(github.title, "Main is healthy");
	const cancelled = github.check(nightly, "cancelled", { jobs: { One: "CANCELLED" } });
	github.attempt(cancelled, { One: "FAILURE", Two: "IN_PROGRESS" }, null);
	github.check(nightly, null, { jobs: { One: "FAILURE", Two: "IN_PROGRESS" } });
	await github.write(30);
	assert.equal(github.title, "Main is healthy", "it can still be cancelled");
});

void test("each attempt of a check counts by its own result and its own time", async () => {
	const github = new FakeGitHub();
	const nightly = "kubernetes-nightly.yml";
	const run = github.check(nightly, "failure");
	github.minute = 20;
	const manual = github.check(nightly, "success", { event: "workflow_dispatch" });
	for (const [result, conclusion] of [
		["IN_PROGRESS", null],
		["CANCELLED", "cancelled"],
		["FAILURE", "failure"],
	] as const) {
		github.attempt(manual, { One: result }, conclusion);
		await github.write(github.minute + 5);
		assert.equal(github.title, "Main is healthy", `the manual run passed once: ${result}`);
	}
	// The next night is cancelled, and the first run passes late.
	github.checks.set(nightly, [run]);
	github.minute = 1440;
	github.check(nightly, "cancelled");
	github.minute = 1805;
	github.attempt(run, { One: "SUCCESS" }, "success");
	assert.doesNotMatch(await github.write(1870), /kubernetes-nightly/u, "it reported an hour ago");
	assert.match(
		await github.write(1805 + 1801),
		/kubernetes-nightly[^]*there is no report since 2026-12-03 06:05/u,
	);
});

void test("runs of pull requests do not hide the reports of a check on main", async () => {
	const github = new FakeGitHub();
	const links = "practice-guidance-links.yml";
	github.check(links, "failure");
	// A fork can name its branch "main".
	for (const branch of ["main", "topic"]) {
		for (let run = 0; run < 60; run += 1) {
			github.check(links, "success", { event: "pull_request", branch });
		}
	}
	github.minute = 5;
	github.check(links, "success", { event: "pull_request" });
	assert.match(
		await github.write(10),
		/practice-guidance-links\.yml`[^]*The newest finished run of this check failed/u,
	);
	github.check(links, "success");
	assert.doesNotMatch(await github.write(15), /practice-guidance/u);
});

void test("a check that does not report in time, or never ran, is not healthy", async () => {
	const github = new FakeGitHub();
	github.check("kubernetes-nightly.yml", "success");
	github.checks.set("cache-gradle.yml", []);
	github.unknown.add("jvm-watch.yml");
	const early = await github.write(1800);
	assert.doesNotMatch(early, /silent/u);
	assert.match(
		early,
		/### `jvm-watch\.yml`\n\n- \*\*What:\*\* GitHub shows no result of this check\.[^\n]*\n- \*\*Link/u,
	);
	assert.equal(github.title, "Main is healthy");
	const late = await github.write(1801);
	assert.equal(github.title, "Main is broken");
	assert.match(late, /every 30 hours, and there is no report since 2026-12-02 00:00 UTC/u);
	assert.match(late, /\*\*Since:\*\* 2026-12-03 06:00 UTC/u);
	assert.match(late, /Check cache-gradle\.yml`\n\n- \*\*What:\*\* This check is silent/u);
	// A failure is a report as well.
	github.check("kubernetes-nightly.yml", "failure");
	assert.doesNotMatch(
		await github.write(1802),
		/Check kubernetes-nightly\.yml`[^]*silent[^]*attention/u,
	);
	assert.equal(github.comments.length, 1, "it was silent before, so the team knows it");
	assert.match(
		await github.write(5000),
		/Check kubernetes-nightly\.yml`\n\n- \*\*What:\*\* The newest finished run of this check failed\./u,
		"a failure stays a failure when no later run reports",
	);
});

void test("only a run on main that tests the usual thing is a report", async () => {
	const github = new FakeGitHub();
	const upgrade = "release-upgrade.yml";
	github.check(upgrade, "success");
	github.minute = 10;
	github.check(upgrade, "failure", { branch: "topic" });
	github.check(upgrade, "failure", { event: "pull_request" });
	github.check(upgrade, "failure", { event: "workflow_dispatch" });
	github.check(upgrade, "failure", { title: "Seeded upgrade with other inputs" });
	await github.write(15);
	assert.equal(github.title, "Main is healthy");
	github.check(upgrade, "failure");
	github.check(upgrade, "success", { title: "Seeded upgrade with other inputs" });
	// A fork can name its branch "main".
	github.check(upgrade, "success", { event: "pull_request" });
	await github.write(20);
	assert.equal(github.title, "Main is broken");
	github.check(upgrade, "success", { event: "workflow_dispatch" });
	await github.write(25);
	assert.equal(github.title, "Main is healthy");
	github.check(upgrade, "failure", { event: "push" });
	await github.write(30);
	assert.equal(github.title, "Main is broken", "nobody started this one by hand");
	const workflow = await readFile(`.github/workflows/${upgrade}`, "utf8");
	assert.ok(workflow.includes(" with other inputs"), "the title of the workflow says it");
});

void test("a failed release stays behind many skipped ones, also while it runs again", async () => {
	const github = new FakeGitHub();
	const event = "workflow_run";
	github.check("release.yml", "success", { event });
	const failed = github.check("release.yml", "failure", { event, jobs: { Sign: "FAILURE" } });
	for (let skipped = 0; skipped < 130; skipped += 1) {
		github.check("release.yml", "skipped", { event });
	}
	const shown = /### `Check release\.yml`\n\n- \*\*What:\*\* .* failed in `Sign`\./u;
	assert.match(await github.write(10), shown);
	assert.equal(github.title, "Main is healthy");
	github.attempt(failed, { Sign: "IN_PROGRESS" }, null);
	assert.match(await github.write(15), shown);
	github.attempt(failed, { Sign: "SUCCESS" }, "success");
	assert.doesNotMatch(await github.write(20), /release\.yml/u);
	// No release passed yet, and a person started this one.
	github.checks.delete("release.yml");
	github.check("release.yml", "failure", { event: "workflow_dispatch" });
	assert.match(await github.write(25), /Check release\.yml`\n\n[^\n]* failed\./u);
});

void test("a promotion counts for its own environment", async () => {
	const github = new FakeGitHub();
	github.deploy("Production", "FAILURE");
	github.minute = 2;
	github.deploy("Production", "INACTIVE");
	github.minute = 5;
	github.deploy("Production", "ERROR");
	github.deploy("Production", "IN_PROGRESS");
	github.deploy("Production", null);
	for (let staging = 0; staging < 120; staging += 1) {
		github.deploy("Staging", "SUCCESS");
	}
	const body = await github.write(10);
	assert.match(body, /### `Promotion to Production`/u);
	assert.match(body, /\*\*Since:\*\* 2026-12-02 00:05 UTC/u);
	assert.doesNotMatch(body, /to Staging/u);
	assert.equal(github.title, "Main is healthy");
	github.deploy("Staging", "FAILURE");
	github.deploy("Production", "SUCCESS");
	const after = await github.write(15);
	assert.match(after, /to Staging/u);
	assert.doesNotMatch(after, /to Production/u);
});

for (const environment of ["Staging", "Production"]) {
	void test(`the issue never says healthy when it could not read the promotions to ${environment}`, async () => {
		const github = new FakeGitHub();
		const notRead = new RegExp(
			`## Not everything was read\\n\\n### \`Deployments to ${environment}\`\\n\\n- \\*\\*What:\\*\\* This issue could not read this`,
			"u",
		);
		await github.write(1);
		github.deployments.set(environment, []);
		assert.match(await github.write(5), notRead);
		assert.equal(github.title, "The state of main is unknown");
		assert.deepEqual(github.comments, []);
		// It was read again, and it failed.
		github.deploy(environment, "FAILURE");
		const failed = await github.write(10);
		assert.equal(github.title, "Main is healthy");
		assert.match(failed, new RegExp(`### \`Promotion to ${environment}\``, "u"));
		assert.doesNotMatch(failed, /Not everything was read/u);
		assert.equal(github.comments.length, 1);
		// A refused or empty answer is no pass, so it ends no fault, and the same failure is no news after it.
		github.refused = environment;
		assert.match(await github.write(15), notRead);
		assert.equal(github.title, "The state of main is unknown");
		github.refused = "";
		await github.write(17);
		assert.equal(github.title, "Main is healthy");
		github.deployments.set(environment, null);
		assert.match(await github.write(20), notRead);
		// The answer ends before the first deployment that has a result.
		github.deployments.delete(environment);
		github.deploy(environment, "FAILURE");
		for (let waiting = 0; waiting < 20; waiting += 1) {
			github.deploy(environment, "QUEUED");
		}
		assert.match(await github.write(25), notRead);
		assert.equal(github.title, "The state of main is unknown");
		assert.equal(github.comments.length, 1);
		// A broken main is more important.
		github.push(FAIL);
		assert.match(await github.write(30), notRead);
		assert.equal(github.title, "Main is broken");
	});
}

void test("the log says how many deployments the writer read for each environment", async (t) => {
	const github = new FakeGitHub();
	const log = t.mock.method(console, "log", () => undefined);
	github.deploy("Staging", "SUCCESS");
	github.deploy("Staging", "SUCCESS");
	await github.write(5);
	assert.deepEqual(
		log.mock.calls.map((call) => call.arguments),
		[["Read 2 deployments to Staging."], ["Read 1 deployments to Production."]],
	);
});

void test("the drill shows the newest push as broken, writes no comment and remembers nothing", async () => {
	const github = new FakeGitHub();
	github.push();
	github.check("cache-gradle.yml", "success");
	github.check("rescan-images.yml", "success");
	const run = github.push(PASS, "success", ["fix: one (#2)", "fix: two (#3)"]);
	// Also the first pass of all can be a drill.
	const drill =
		/# Drill: main is broken\n[^]*`main` has no known fault[^]*## Drill: a broken `main` looks like this\n\nDo not start new work[^]*### `Example job`\n\n- \*\*What:\*\* This job fails on `main`\.\n- \*\*Since:\*\* [^\n]*\n- \*\*First failed with:\*\* `fix: two \(#3\)`, `fix: one \(#2\)`\. One of these[^\n]*\n- \*\*Link:\*\* (?<link>\S+)/u;
	assert.equal(drill.exec(await github.write(5, true))?.groups?.link, run.html_url);
	assert.equal(github.title, "Drill: main is broken");
	github.check("rescan-images.yml", "failure");
	assert.doesNotMatch(await github.write(10), /[Dd]rill|Example/u);
	assert.equal(github.title, "Main is healthy");
	assert.deepEqual(github.comments, [], "the first pass was still to come");
	// A check that fails during the drill is news for the pass after it.
	github.check("cache-gradle.yml", "failure");
	const during = await github.write(15, true);
	assert.match(during, drill);
	assert.match(during, /## Checks that need attention[^]*cache-gradle/u);
	assert.deepEqual(github.comments, []);
	await github.write(20);
	assert.equal(github.comments.length, 1);
	assert.match(github.lastComment, /cache-gradle/u);
	// A real fault wins, and calls the team.
	github.push(FAIL);
	assert.doesNotMatch(await github.write(25, true), /[Dd]rill|Example/u);
	assert.equal(github.title, "Main is broken");
	assert.equal(github.comments.length, 2);
	// Without a push there is no example.
	const empty = new FakeGitHub();
	await empty.write(5, true);
	assert.equal(empty.title, "Main is healthy");
});

void test("the name of a job cannot notify, link or format anything", async () => {
	const github = new FakeGitHub();
	const name = `Quality\n# Heading \u202E\` @team <img src=x> --> #99 [x](https://evil.example) ${"long ".repeat(500)}`;
	github.push({ [name]: "FAILURE" }, "failure", [name.replaceAll("\n", " ")]);
	const body = await github.write(5);
	for (const shown of [body, github.lastComment.replace("@hephaestus-build/maintainer", "")]) {
		const outside = shown.replaceAll(/`[^`\n]*`/gu, "");
		assert.match(shown, /`Quality # Heading ' @team/u);
		assert.doesNotMatch(outside, /@|#99|<|evil|# Heading|`/u);
		assert.ok(!shown.includes("\u202E"));
		assert.ok(shown.length < 2000);
	}
	await github.write(10);
	assert.equal(github.comments.length, 1, "the memory knows the name");
});

void test("a job with the name of a property of an object is remembered", async () => {
	for (const name of ["__proto__", "constructor", "toString"]) {
		const github = new FakeGitHub();
		github.push({ [name]: "FAILURE" });
		await github.write(5);
		await github.write(10);
		assert.equal(github.comments.length, 1, name);
		github.push({ [name]: "SUCCESS" });
		await github.write(15);
		assert.match(github.lastComment, /is no longer reported/u);
	}
});

void test("the issue says what it watches, and what it does not watch", async () => {
	const github = new FakeGitHub();
	const scope = "It does not watch a job that runs only in merge groups";
	const healthy = await github.write(5);
	assert.ok(healthy.includes(scope));
	github.push(FAIL);
	const broken = await github.write(10);
	assert.ok(broken.includes(scope));
});

void test("a storm of failures fits into the issue", async () => {
	const github = new FakeGitHub();
	const jobs = Array.from({ length: 45 }, (_, index) => `Job ${index} ${"x".repeat(100)}`);
	const changes = Array.from({ length: 20 }, () => "x".repeat(200));
	for (let push = 0; push < 120; push += 1) {
		github.push({ [jobs[0] ?? ""]: "FAILURE" });
	}
	github.push(Object.fromEntries(jobs.map((job) => [job, "FAILURE"])), "failure", changes);
	const body = await github.write(5);
	assert.equal(body.match(/^### /gmu)?.length, 20);
	assert.match(body, /\nAnd 25 more\./u);
	assert.ok(text(github.issue.body).length < 65_536);
	await github.write(10);
	assert.equal(github.comments.length, 1);
});

void test("the writer finds its own issue, also when a person closed it, and no other one", async () => {
	const github = new FakeGitHub();
	github.issues.push(
		...Array.from({ length: 120 }, (_, number) => ({
			number: 100 + number,
			body: `Quotes ${MARKER}`,
		})),
		{ number: 8, body: `${MARKER} a pull request`, pull_request: {} },
	);
	await github.write(5);
	Object.assign(github.issue, { state: "closed" });
	github.issues.reverse();
	await github.write(10);
	assert.equal(github.issue.state, "open");
	assert.equal(github.issues.length, 122, "one new issue, and not two");
});

void test("a writer that stops half-way repeats the news and does not lose it", async () => {
	for (const [stops, isNew] of [
		["issues/7/comments", true],
		["issues/7", true],
		["issues/7/comments", false],
		["issues/7", false],
	] as const) {
		const github = new FakeGitHub();
		if (!isNew) {
			github.push();
			await github.write(1);
		}
		github.push(FAIL);
		const send = github.send.bind(github);
		github.send = async (method, path, body) => {
			if (path === stops) {
				throw new Error("GitHub is down");
			}
			return send(method, path, body);
		};
		await assert.rejects(github.write(5));
		const isShown = isNew || stops !== "issues/7";
		assert.equal(
			github.title,
			isShown ? "Main is broken" : "Main is healthy",
			"no comment hides it",
		);
		github.send = send;
		await github.write(10);
		assert.match(github.lastComment, /Main is broken/u, stops);
		assert.equal(github.issues.length, 1);
	}
});

const memory = (value: unknown) => Buffer.from(JSON.stringify(value)).toString("base64");
void test("a damaged memory calls the team again only for a broken main", async () => {
	const memories = [
		"",
		"%%%",
		memory(null),
		memory({ [SERVER]: 7 }),
		memory([7]),
		memory([{ name: 1, called: true }]),
		memory([{ name: SERVER }]),
	];
	for (const damaged of memories) {
		const github = new FakeGitHub();
		github.push();
		await github.write(1);
		github.push(FAIL);
		github.check("cache-gradle.yml", "failure");
		await github.write(5);
		const body = text(github.issue.body);
		github.issue.body = body.replace(/<!-- memory .* -->$/u, `<!-- memory ${damaged} -->`);
		await github.write(10);
		assert.equal(github.title, "Main is broken");
		assert.equal(github.comments.length, 2, damaged);
		assert.match(github.lastComment, /Quality/u);
		assert.doesNotMatch(github.lastComment, /cache-gradle/u);
	}
});

const byName = (a: unknown, b: unknown) => String(a).localeCompare(String(b));
/** The hours between two runs of a schedule, for the shapes that this repository uses. */
function periodOf(cron: string): number {
	const fields = cron.split(" ");
	if (fields[4] !== "*") {
		return 168;
	}
	return fields[1] === "*" ? 1 : 24;
}

void test("the workflow hears each check, and each schedule has a time by which it must report", async () => {
	const status = asRecord(
		parse(await readFile(".github/workflows/main-status.yml", "utf8")),
		"status",
	);
	const trigger = asRecord(asRecord(status.on, "on").workflow_run, "workflow_run");
	const branches = asArray(trigger.branches, "branches").map(text);
	assert.deepEqual(branches, ["main"]);
	const names: unknown[] = ["CI/CD"];
	const scheduled: string[] = [];
	for await (const place of glob(".github/workflows/*.yml")) {
		const file = place.replace(/^.*[/\\]/u, "");
		const workflow = asRecord(parse(await readFile(place, "utf8")), place);
		const on = asRecord(workflow.on, `${place}.on`);
		if (CHECKS[file] !== undefined) {
			names.push(workflow.name);
		}
		if (on.schedule !== undefined) {
			scheduled.push(file);
			const cron = text(asRecord(asArray(on.schedule, "schedule")[0], "entry").cron);
			const period = periodOf(cron);
			assert.ok(
				(CHECKS[file]?.hours ?? 0) > period,
				`${file} must report in more than ${period} hours`,
			);
		}
	}
	assert.deepEqual(
		asArray(trigger.workflows, "workflows").toSorted(byName),
		names.toSorted(byName),
	);
	assert.deepEqual(
		Object.keys(CHECKS)
			.filter((file) => CHECKS[file]?.hours !== undefined)
			.toSorted(byName),
		scheduled.toSorted(byName),
	);
});

void test("only trusted runs start the writer, and none of them stops a writer or takes its place", async () => {
	const status = asRecord(
		parse(await readFile(".github/workflows/main-status.yml", "utf8")),
		"status",
	);
	const write = asRecord(asRecord(status.jobs, "jobs").write, "write");
	// GitHub applies a group on the workflow before it reads the condition of the job.
	assert.equal(status.concurrency, undefined);
	assert.deepEqual(status.permissions, {});
	assert.deepEqual(write.permissions, {
		actions: "read",
		contents: "read",
		deployments: "read",
		issues: "write",
	});
	const { workflow_run: trigger, workflow_dispatch: manual } = asRecord(status.on, "on");
	const { drill } = asRecord(asRecord(manual, "manual").inputs, "inputs");
	assert.equal(asRecord(drill, "drill").type, "boolean");
	assert.equal(asRecord(drill, "drill").default, false);
	assert.deepEqual(asRecord(trigger, "workflow_run").types, ["completed"]);
	// It runs the default branch and nothing of the run that it hears about.
	const [checkout, ...steps] = asArray(write.steps, "steps").map((step) => asRecord(step, "step"));
	assert.match(text(checkout?.uses), /^actions\/checkout@[\da-f]{40}$/u);
	assert.deepEqual(checkout?.with, { "persist-credentials": false });
	assert.doesNotMatch(JSON.stringify(steps), /github\.(?:event|head_ref|ref_name)/u);
	const commands = steps.flatMap(({ run, env }) => (run === undefined ? [] : [{ run, env }]));
	assert.deepEqual(commands, [
		{
			run: "node scripts/main-status.ts",
			env: { DRILL: `\${{ inputs.drill }}`, GH_TOKEN: `\${{ github.token }}` },
		},
	]);
	assert.deepEqual(write.concurrency, { group: "main-status", "cancel-in-progress": false });
	const condition = text(write.if);
	const starts = (run: object, github: object = {}) =>
		expandExpressions(`\${{ ${condition} }}`, {
			github: {
				ref: "refs/heads/main",
				event_name: "workflow_run",
				repository: "owner/repo",
				event: {
					workflow_run: {
						event: "push",
						head_repository: { full_name: "owner/repo" },
						...run,
					},
				},
				...github,
			},
		});
	assert.equal(starts({}), "true");
	assert.equal(starts({ event: "pull_request" }), "false");
	assert.equal(starts({ head_repository: { full_name: "fork/repo" } }), "false");
	assert.equal(starts({}, { event_name: "workflow_dispatch" }), "true");
	assert.equal(starts({}, { event_name: "workflow_dispatch", ref: "refs/heads/topic" }), "false");
});
