import assert from "node:assert/strict";
import { glob, readFile } from "node:fs/promises";
import { test } from "node:test";
import { runInNewContext } from "node:vm";

import { parse } from "yaml";

import { expandExpressions, parseDocument } from "./ci-contract-support.ts";
import { asArray, asRecord, asString } from "./lib/json.ts";

const observer = asRecord(
	parse(await readFile(".github/workflows/scheduled-failures.yml", "utf8")),
	"observer",
);
const trigger = asRecord(asRecord(observer.on, "on").workflow_run, "workflow_run");
const jobs = asRecord(observer.jobs, "jobs");
const report = asRecord(jobs.report, "report");
const step = asRecord(
	asArray(report.steps, "steps").find(
		(each) => asRecord(each, "step").name === "Notify maintainers of a failed check",
	),
	"step",
);
const script = asString(asRecord(step.with, "with").script, "script");

void test("every scheduled workflow has a notification owner", async () => {
	const watched = asArray(trigger.workflows, "workflows").map((value) =>
		asString(value, "workflow name"),
	);
	const scheduled: string[] = [];
	for await (const file of glob(".github/workflows/*.yml")) {
		const workflow = asRecord(parse(await readFile(file, "utf8")), file);
		const on = asRecord(workflow.on, `${file}.on`);
		if (on.schedule === undefined) {
			continue;
		}
		const name = asString(workflow.name, "workflow.name");
		scheduled.push(name);
		assert.ok(watched.includes(name), name);
	}
	assert.deepEqual(watched.toSorted(), [...scheduled, "CI/CD"].toSorted());
});

async function notify(
	existing: { number: number; body: string; title?: string }[] = [],
	comments: { user: { login: string }; body: string }[] = [],
	fail = false,
	nativeJobs?: object[],
	name?: string,
) {
	const writes: { kind: string; input: Record<string, unknown> }[] = [];
	const list = Symbol("issues");
	const listComments = Symbol("comments");
	const listJobs = Symbol("jobs");
	const completed: unknown = runInNewContext(`(async () => { ${script} })()`, {
		context: {
			repo: { owner: "owner", repo: "repo" },
			payload: {
				workflow_run: {
					workflow_id: 7,
					id: 42,
					run_attempt: 2,
					name: name ?? (nativeJobs === undefined ? "Weekly check" : "Security / Rescan images"),
					conclusion: "failure",
					html_url: "https://github.com/owner/repo/actions/runs/42",
				},
			},
		},
		github: {
			rest: {
				actions: { listJobsForWorkflowRunAttempt: listJobs },
				issues: {
					listForRepo: list,
					listComments,
					create: async (input: Record<string, unknown>) => {
						writes.push({ kind: "create", input });
					},
					createComment: async (input: Record<string, unknown>) => {
						writes.push({ kind: "comment", input });
					},
				},
			},
			paginate: async (endpoint: unknown, input: Record<string, unknown>) => {
				if (fail) {
					throw new Error("HTTP 503");
				}
				if (endpoint === listJobs) {
					assert.equal(input.attempt_number, 2);
					return nativeJobs;
				}
				if (endpoint === list) {
					assert.equal(input.creator, "github-actions[bot]");
					return existing;
				}
				assert.equal(endpoint, listComments);
				return comments;
			},
		},
	});
	await completed;
	return writes;
}

void test("only a failed seeded upgrade on a trusted main push alerts maintainers", async () => {
	assert.deepEqual(trigger.branches, ["main"]);
	const ci = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
	const upgrade = parseDocument(await readFile(".github/workflows/release-upgrade.yml", "utf8"));
	const names = ["upgrade", "postgres-major"].map(
		(job) =>
			`${String(ci.getIn(["jobs", "Database-upgrade", "name"]))} / ${String(upgrade.getIn(["jobs", job, "name"]))}`,
	);
	const run = {
		name: "CI/CD",
		event: "push",
		head_branch: "main",
		head_repository: { full_name: "owner/repo" },
		conclusion: "failure",
	};
	const runs = (overrides: Record<string, unknown>) =>
		expandExpressions(`\${{ ${asString(report.if, "condition")} }}`, {
			github: { repository: "owner/repo", event: { workflow_run: { ...run, ...overrides } } },
		});
	assert.equal(runs({}), "true");
	assert.equal(runs({ conclusion: "timed_out" }), "true");
	for (const overrides of [
		{ event: "pull_request" },
		{ event: "merge_group" },
		{ event: "workflow_dispatch" },
		{ head_branch: "other" },
		{ head_repository: { full_name: "fork/repo" } },
		{ conclusion: "success" },
	]) {
		assert.equal(runs(overrides), "false", JSON.stringify(overrides));
	}
	assert.deepEqual(
		await notify([], [], false, [{ name: "Build", conclusion: "failure" }], run.name),
		[],
	);
	for (const [name, conclusion] of names.flatMap((job) => [
		[job, "failure"],
		[job, "timed_out"],
	])) {
		const upgradeJobs = [{ name, conclusion }];
		const [created] = await notify([], [], false, upgradeJobs, run.name);
		assert.ok(created);
		assert.equal(created.input.title, "Seeded upgrade failed on main");
		const body = asString(created.input.body, "body");
		assert.match(body, /@hephaestus-build\/maintainer/u);
		assert.deepEqual(await notify([{ number: 1, body }], [], false, upgradeJobs, run.name), []);
	}
});

void test("scheduled failures notify the maintainer team once per attempt", async () => {
	const [created] = await notify();
	assert.ok(created);
	assert.equal(created.kind, "create");
	const body = asString(created.input.body, "body");
	assert.match(body, /@hephaestus-build\/maintainer/u);
	assert.match(body, /attempt 2/u);
	assert.deepEqual(await notify([{ number: 1, body }]), []);
	const open = [{ number: 1, body: "<!-- hephaestus:scheduled-failure:7 -->" }];
	const [update] = await notify(open);
	assert.ok(update);
	assert.equal(update.kind, "comment");
	assert.equal(update.input.issue_number, 1);
	assert.deepEqual(await notify(open, [{ user: { login: "github-actions[bot]" }, body }]), []);
	const untrustedReplay = await notify(open, [{ user: { login: "contributor" }, body }]);
	assert.equal(untrustedReplay.length, 1);
	await assert.rejects(notify([], [], true), /HTTP 503/u);
});

void test("the shared reporter covers timeouts but leaves successful specific notifications alone", async () => {
	assert.deepEqual(
		await notify([], [], false, [
			{ conclusion: "failure", steps: [{ name: "Report a failed rescan", conclusion: "success" }] },
		]),
		[],
	);
	const timedOut = await notify([], [], false, [{ conclusion: "timed_out", steps: [] }]);
	assert.equal(timedOut.length, 1);
	const failedNotice = await notify([], [], false, [
		{ conclusion: "failure", steps: [{ name: "Report a failed rescan", conclusion: "failure" }] },
	]);
	assert.equal(failedNotice.length, 1);
});

const byName = (a: string | undefined, b: string | undefined) => (a ?? "").localeCompare(b ?? "");

void test("the shared reporter knows every failure reporter of the workflows that report their own", async () => {
	const named = /const reporters = \[(?<names>[^\]]*)\]/u.exec(script)?.groups?.names;
	assert.ok(named !== undefined && named !== "", "the reporters list");
	const reporters = [...named.matchAll(/'(?<name>[^']+)'/gu)].map((match) => match.groups?.name);
	const own: string[] = [];
	for (const file of [
		".github/workflows/rescan-images.yml",
		".github/workflows/kubernetes-nightly.yml",
	]) {
		const workflow = asRecord(parse(await readFile(file, "utf8")), file);
		for (const job of Object.values(asRecord(workflow.jobs, `${file}.jobs`))) {
			for (const each of asArray(asRecord(job, "job").steps ?? [], "steps")) {
				const entry = asRecord(each, "step");
				if (typeof entry.if === "string" && /\bfailure\(\)/u.test(entry.if)) {
					own.push(asString(entry.name, "step.name"));
				}
			}
		}
	}
	// A reporter outside the list makes a second issue for a failure its own step already reported.
	assert.deepEqual(own.toSorted(byName), reporters.toSorted(byName));
	assert.deepEqual(
		await notify([], [], false, [
			{
				conclusion: "failure",
				steps: [{ name: "Report a failed deployed rescan", conclusion: "success" }],
			},
		]),
		[],
	);
});

void test("a failed Host watch run whose own report succeeded files nothing more", async () => {
	const checksFailed = { conclusion: "failure", steps: [] };
	assert.deepEqual(
		await notify(
			[],
			[],
			false,
			[checksFailed, { name: "Report a failure", conclusion: "success", steps: [] }],
			"Release / Host watch",
		),
		[],
	);
	const unreported = await notify(
		[],
		[],
		false,
		[checksFailed, { name: "Report a failure", conclusion: "failure", steps: [] }],
		"Release / Host watch",
	);
	assert.equal(unreported.length, 1);
});

/** Runs one github-script step of the platform rescan against stand-in issues, and returns its writes. */
async function platformRescanStep(
	name: string,
	open: { number: number; body: string; pull_request?: object }[],
) {
	const workflow = asRecord(
		parse(await readFile(".github/workflows/rescan-images.yml", "utf8")),
		"rescan-images",
	);
	const platform = asRecord(
		asRecord(workflow.jobs, "jobs")["dependencies-and-platform"],
		"dependencies-and-platform job",
	);
	const entry = asRecord(
		asArray(platform.steps, "steps").find((each) => asRecord(each, "step").name === name),
		name,
	);
	const code = asString(asRecord(entry.with, "with").script, "script");
	const writes: { kind: string; input: Record<string, unknown> }[] = [];
	const record = (kind: string) => async (input: Record<string, unknown>) => {
		writes.push({ kind, input });
	};
	const list = Symbol("issues");
	await runInNewContext(`(async () => { ${code} })()`, {
		context: { repo: { owner: "owner", repo: "repo" }, serverUrl: "https://github.com", runId: 9 },
		github: {
			rest: {
				issues: {
					listForRepo: list,
					create: record("create"),
					createComment: record("comment"),
					update: record("update"),
				},
			},
			paginate: async (endpoint: unknown, input: Record<string, unknown>) => {
				assert.equal(endpoint, list);
				assert.equal(input.state, "open");
				assert.equal(input.creator, "github-actions[bot]");
				return open;
			},
		},
	});
	return { entry, writes };
}

void test("the platform rescan closes the issue it opened once a run passes", async () => {
	const failed = await platformRescanStep("Notify maintainers when the rescan is unavailable", []);
	const opened = failed.writes.find((write) => write.kind === "create");
	const body = asString(opened?.input.body, "issue body");
	assert.match(body, /next passing run closes this issue/u);

	const own = { number: 6080, body };
	const other = { number: 7, body: "<!-- hephaestus:scheduled-failure:3 -->" };
	const pull = { number: 8, body, pull_request: {} };
	const passed = await platformRescanStep(
		"Close the unavailable-rescan issue when the rescan passes",
		[own, other, pull],
	);
	assert.equal(passed.entry.if, "success()");
	// Only the issue with the marker that the failure step writes, never another issue or a pull request.
	assert.deepEqual(
		passed.writes.map(({ kind, input }) => [kind, input.issue_number]),
		[
			["comment", 6080],
			["update", 6080],
		],
	);
	assert.match(asString(passed.writes[0]?.input.body, "comment"), /actions\/runs\/9/u);
	assert.equal(passed.writes[1]?.input.state, "closed");
	const quiet = await platformRescanStep(
		"Close the unavailable-rescan issue when the rescan passes",
		[],
	);
	assert.deepEqual(quiet.writes, []);
});
