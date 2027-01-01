import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import { mkdir, mkdtemp, readFile, rm, stat, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { describe, test } from "node:test";

import { data, Evaluator, Lexer, Parser } from "@actions/expressions";
import { Minimatch } from "minimatch";
import { type Document, isMap, isSeq } from "yaml";

import { pathFilters } from "./check-affected.ts";
import {
	type Completion,
	numberedIntegrationJobs,
	bashRunsRunnerSteps,
	expandExpressions,
	jobRuns,
	jobsOf,
	namedStep,
	needsOf,
	parseDocument,
	render,
	runScript,
	runStep,
} from "./ci-contract-support.ts";
import { NEXT_CHANGELOG_DIRECTORY } from "./lib/changelog.ts";
import {
	environmentForGitFixture,
	environmentWithoutGitRepository,
} from "./lib/git-environment.ts";
import { databaseJobs } from "./lib/integration-durations.ts";
import { asRecord, asString } from "./lib/json.ts";
import { DRAFT_TIER_STEP, REUSED_DRAFT_STEP } from "./report-ci-latency.ts";
import { REUSABLE_LEGS, draftRecord } from "./resolve-draft-run.ts";

// docs/contributor/ci-cd.mdx § Draft tier owns the reasons for these tests. They evaluate the
// workflow's own conditions for one pull request, from its changed paths to the leaf jobs of the
// reusable workflows whose legs the tier selects, so a condition that lets a heavy leg back onto a
// draft fails here and not on the shared runners.

const workflowSource = await readFile(".github/workflows/cicd.yml", "utf8");
const cicd = parseDocument(workflowSource);

/** The reusable workflows whose own jobs the tier selects; any other caller is one leg. */
const EXPANDED: Record<string, string> = {
	Quality: ".github/workflows/ci-quality-gates.yml",
	Build: ".github/workflows/ci-build.yml",
	Test: ".github/workflows/ci-tests.yml",
	"Browser-tests": ".github/workflows/ci-browser-tests.yml",
};
const called = new Map<string, Document>(
	await Promise.all(
		Object.entries(EXPANDED).map(
			async ([caller, file]) => [caller, parseDocument(await readFile(file, "utf8"))] as const,
		),
	),
);

/** The jobs that report on the run rather than verify it. */
const REPORTING = /^(?:all-ci-passed|report-|fail-fast-)/u;

const filters = pathFilters(workflowSource);

const compile = (pattern: string) => new Minimatch(pattern, { dot: true });

/** Each filter's patterns, compiled once: one test matches every tracked file against them. */
const matchers = Object.entries(filters).map(([name, patterns]) => ({
	name,
	included: patterns.filter((pattern) => !pattern.startsWith("!")).map(compile),
	excluded: patterns
		.filter((pattern) => pattern.startsWith("!"))
		.map((pattern) => compile(pattern.slice(1))),
}));

/** The filter outputs for added or edited `files`, as `dorny/paths-filter` with `some-with-excludes` decides. */
function filterOutputs(files: readonly string[]): Record<string, string> {
	return Object.fromEntries(
		matchers.flatMap(({ name, included, excluded }) => {
			const matching = files.filter(
				(file) =>
					included.some((pattern) => pattern.match(file)) &&
					!excluded.some((pattern) => pattern.match(file)),
			);
			return [
				[name, String(matching.length > 0)],
				[`${name}_count`, String(matching.length)],
			];
		}),
	);
}

// A server change with its unit test, a web app change that also changes the Storybook setup, an
// extension change, an install script and a release note. None of them reaches the chart, the runtime or the drills.
const CHANGE = filterOutputs([
	"server/application/src/main/java/de/tum/cit/aet/hephaestus/practices/practice/PracticeService.java",
	"server/application/src/test/java/de/tum/cit/aet/hephaestus/practices/practice/PracticeServiceTest.java",
	"webapp/src/components/practice/PracticeCard.tsx",
	"webapp/.storybook/preview.tsx",
	"extension/src/background/index.ts",
	"scripts/enable-hooks.ts",
	".changeset/draft-tier.md",
]);

interface PullRequest {
	/** The draft state in the event payload, which a re-run replays. */
	readonly draft: boolean;
	/** The live `ci:full` read. */
	readonly full: "true" | "false";
	/** The live draft read, when it differs from the payload: a re-run after `ready_for_review`. */
	readonly liveDraft?: boolean;
	/** The legs that `scripts/resolve-draft-run.ts` found in the draft run of the same merge commit. */
	readonly verified?: readonly string[];
	/** The opt-in step failed before it wrote any output. */
	readonly readFailed?: boolean;
	/** The head branch lives in a fork. */
	readonly fork?: boolean;
	/** The base is another pull request's branch, so the run is a layer of a stack. */
	readonly layer?: boolean;
	/** The diff changes the version, which makes a push to `main` repeat the source checks. */
	readonly versionBump?: boolean;
	/** The diff has a path that no quality leg names. */
	readonly unnamedPath?: boolean;
}

const migrationFile = (name: string) => `${NEXT_CHANGELOG_DIRECTORY}/202611260000${name}.xml`;

/** What the opt-in step wrote: the live labels, base and draft state, or nothing after a failed read. */
function optIn(pullRequest: PullRequest): Record<string, string> {
	if (pullRequest.readFailed === true) {
		return {};
	}
	const draft = String(pullRequest.liveDraft ?? pullRequest.draft);
	const layer = pullRequest.layer === true;
	return {
		full: pullRequest.full,
		images: "false",
		light: String(layer && pullRequest.full === "false"),
		base: layer ? "lower-layer" : "main",
		draft,
	};
}

function dictionary(context: Record<string, unknown>): data.Dictionary {
	const converted: unknown = JSON.parse(JSON.stringify(context), data.reviver);
	assert.ok(converted instanceof data.Dictionary);
	return converted;
}

function github(pullRequest: PullRequest, event = "pull_request") {
	if (event === "merge_group") {
		return {
			event_name: event,
			repository: "hephaestus-build/Hephaestus",
			head_ref: "",
			ref_name: "gh-readonly-queue/main/pr-1-head",
			event: {
				repository: { default_branch: "main" },
				merge_group: { head_sha: "head", base_sha: "base", base_ref: "refs/heads/main" },
			},
		};
	}
	return {
		event_name: event,
		repository: "hephaestus-build/Hephaestus",
		head_ref: "feature",
		ref_name: "1/merge",
		event: {
			repository: { default_branch: "main" },
			pull_request: {
				draft: pullRequest.draft,
				number: 1,
				head: {
					sha: "head",
					repo: {
						full_name:
							pullRequest.fork === true ? "contributor/Hephaestus" : "hephaestus-build/Hephaestus",
					},
				},
				base: { sha: "base", ref: "main" },
			},
		},
	};
}

/** Every `detect-changes` output for a pull request into the default branch. */
function detect(
	pullRequest: PullRequest,
	change = CHANGE,
	event = "pull_request",
): Record<string, string> {
	const context = dictionary({
		github: github(pullRequest, event),
		inputs: {},
		steps: {
			filter: { outputs: change },
			// The opt-in step runs only for a pull request, so a merge group has none of its outputs.
			opt_in: { outputs: event === "pull_request" ? optIn(pullRequest) : {} },
			release_candidate: { outputs: { "release-candidate": "false" } },
			rename_only: { outputs: { "rename-only": "false" } },
			draft_run: {
				outputs:
					pullRequest.verified === undefined ? {} : { legs: JSON.stringify(pullRequest.verified) },
			},
			alias_base: { outputs: { commit: "base" } },
			queue_run: { outputs: {} },
			version_bump: { outputs: { changed: String(pullRequest.versionBump === true) } },
			unnamed_paths: { outputs: { found: String(pullRequest.unnamedPath === true) } },
			version: { outputs: { version: "1.0.0" } },
			group_base: { outputs: {} },
		},
	});
	const declared = cicd.getIn(["jobs", "detect-changes", "outputs"]);
	assert.ok(isMap(declared));
	return Object.fromEntries(
		declared.items.map((item) => {
			const body = /^\$\{\{ (?<body>.+) \}\}$/su.exec(String(item.value))?.groups?.body;
			assert.ok(body !== undefined, `${String(item.key)} is one expression`);
			const parsed = new Parser(new Lexer(body).lex().tokens, ["github", "steps", "inputs"], []);
			return [
				String(item.key),
				new Evaluator(parsed.parse(), context).evaluate().coerceString(),
			] as const;
		}),
	);
}

/** A `detect-changes` output or step condition, with or without its `${{ }}`, for one event and its steps. */
function evaluate(
	source: unknown,
	event: string,
	steps: Record<string, unknown>,
	fork = false,
): string {
	const body = asString(source, "condition").replace(/^\$\{\{ (?<body>.+) \}\}$/su, "$<body>");
	const parsed = new Parser(new Lexer(body).lex().tokens, ["github", "steps"], []).parse();
	const head = {
		repo: { full_name: fork ? "contributor/Hephaestus" : "hephaestus-build/Hephaestus" },
	};
	const context = dictionary({
		github: {
			event_name: event,
			repository: "hephaestus-build/Hephaestus",
			event: event === "pull_request" ? { pull_request: { head } } : {},
		},
		steps,
	});
	return new Evaluator(parsed, context).evaluate().coerceString();
}

/** The facts of a ready run that may reuse its draft run. The value `unread` is a label read that failed. */
const READY_EVENT = {
	event: "pull_request",
	action: "ready_for_review",
	attempt: 1,
	head: "hephaestus-build/Hephaestus",
	draft: "false",
	full: "false",
	light: "false",
	candidate: "false",
	renameOnly: "false",
};

/** Whether a `Changes` step with this condition runs, for a ready event with `change`. */
function draftRunStep(condition: unknown, change: Partial<typeof READY_EVENT>): boolean {
	const facts = { ...READY_EVENT, ...change };
	const parsed = new Parser(
		new Lexer(asString(condition, "condition")).lex().tokens,
		["github", "steps"],
		[],
	).parse();
	const context = dictionary({
		github: {
			event_name: facts.event,
			repository: "hephaestus-build/Hephaestus",
			run_attempt: facts.attempt,
			event: {
				action: facts.action,
				pull_request: { head: { repo: { full_name: facts.head } } },
			},
		},
		steps: {
			opt_in: {
				outputs: Object.fromEntries(
					Object.entries({ draft: facts.draft, full: facts.full, light: facts.light }).filter(
						([, value]) => value !== "unread",
					),
				),
			},
			release_candidate: { outputs: { "release-candidate": facts.candidate } },
			rename_only: { outputs: { "rename-only": facts.renameOnly } },
		},
	});
	return new Evaluator(parsed, context).evaluate().coerceString() === "true";
}

/** The jobs of `workflow` in an order where each follows what it needs. */
function ordered(workflow: Document, include: (name: string) => boolean): string[] {
	const jobs = workflow.get("jobs");
	assert.ok(isMap(jobs));
	const order: string[] = [];
	const visit = (name: string): void => {
		if (order.includes(name)) {
			return;
		}
		for (const need of needsOf(workflow, name)) {
			visit(need);
		}
		order.push(name);
	};
	for (const item of jobs.items) {
		if (include(String(item.key))) {
			visit(String(item.key));
		}
	}
	return order;
}

/** A reusable workflow's inputs as its caller passes them, with the declared defaults. */
function callerInputs(
	caller: string,
	workflow: Document,
	context: Record<string, unknown>,
): Record<string, string> {
	const declared = workflow.getIn(["on", "workflow_call", "inputs"]);
	assert.ok(isMap(declared));
	const defaults = Object.fromEntries(
		declared.items.map((item) => {
			assert.ok(isMap(item.value));
			const fallback = item.value.get("default");
			return [
				String(item.key),
				fallback === undefined ? "" : asString(fallback, "default"),
			] as const;
		}),
	);
	const passed = cicd.getIn(["jobs", caller, "with"]);
	assert.ok(isMap(passed));
	for (const item of passed.items) {
		assert.ok(String(item.key) in defaults, `${caller} passes ${String(item.key)}, undeclared`);
	}
	return {
		...defaults,
		...Object.fromEntries(
			passed.items.map((item) => [String(item.key), expandExpressions(item.value, context)]),
		),
	};
}

/** Whether a step of `job` in `workflow` runs for `inputs`, its condition read alone. */
function stepRuns(workflow: Document, job: string, name: string, inputs: Record<string, string>) {
	const condition = namedStep(workflow, ["jobs", job], name).get("if");
	if (condition === undefined) {
		return true;
	}
	const source = asString(condition, `${name} condition`).replaceAll(/^\$\{\{\s*|\s*\}\}$/gu, "");
	const cancelled = {
		name: "cancelled",
		minArgs: 0,
		maxArgs: 0,
		call: () => new data.BooleanData(false),
	};
	const parsed = new Parser(
		new Lexer(source).lex().tokens,
		["inputs", "steps"],
		[cancelled],
	).parse();
	const context = dictionary({ inputs, steps: { build: { outcome: "success" } } });
	return (
		new Evaluator(parsed, context, new Map([[cancelled.name, cancelled]]))
			.evaluate()
			.coerceString() === "true"
	);
}

/** The steps of Webapp Storybook build that need a browser. The job itself still runs, to build Storybook. */
const STORY_BROWSER_CHECKS = [
	"Check the generated assets",
	"Check affected story renders",
	"Play selected stories in plain frames",
];

/**
 * The legs that one pull-request run starts, every job it needs succeeding, as display names. A
 * caller of an expanded reusable workflow is its jobs, and Webapp Storybook build also names its browser
 * checks, which its steps select.
 */
function simulate(pullRequest: PullRequest, change = CHANGE, eventName = "pull_request") {
	const outputs = detect(pullRequest, change, eventName);
	const event = github(pullRequest, eventName);
	const completions: Record<string, Completion> = {
		"detect-changes": { result: "success", outputs },
	};
	const legs: string[] = ["Changes"];
	for (const name of ordered(cicd, (job) => !REPORTING.test(job))) {
		if (name === "detect-changes") {
			continue;
		}
		const runs = jobRuns(cicd, name, eventName, completions);
		// The build reports what it pushed, and the publication the index that it signed.
		const digests: Record<string, Record<string, string>> = {
			"Image-build": {
				"amd64-digests":
					'{"server":"sha256:server","runtime":"sha256:runtime","postgres":"sha256:postgres"}',
			},
			Docker: { "server-digest": "sha256:index" },
		};
		completions[name] = {
			result: runs ? "success" : "skipped",
			outputs: runs ? (digests[name] ?? {}) : {},
		};
		if (!runs) {
			continue;
		}
		const display = asString(cicd.getIn(["jobs", name, "name"]) ?? name, `${name} name`);
		const workflow = called.get(name);
		if (workflow === undefined) {
			legs.push(display);
			continue;
		}
		const inputs = callerInputs(name, workflow, { github: event, needs: completions });
		const inner: Record<string, Completion> = {};
		for (const job of ordered(workflow, () => true)) {
			const selected = jobRuns(workflow, job, eventName, inner, false, inputs);
			inner[job] = { result: selected ? "success" : "skipped" };
			if (selected) {
				legs.push(`${display} / ${String(workflow.getIn(["jobs", job, "name"]))}`);
				if (job === "webapp-storybook-build") {
					legs.push(
						...STORY_BROWSER_CHECKS.filter((check) => stepRuns(workflow, job, check, inputs)).map(
							(check) => `${display} / Webapp Storybook build / ${check}`,
						),
					);
				}
			}
		}
		// GitHub skips a caller whose jobs all skip.
		if (Object.values(inner).every(({ result }) => result === "skipped")) {
			completions[name] = { result: "skipped" };
		}
	}
	return {
		legs: legs.toSorted(),
		outputs,
		results: Object.fromEntries(
			Object.entries(completions).map(([name, completion]) => [name, completion.result]),
		),
	};
}

// What every one of these pull requests runs: Changes, the cheap quality legs and their own tests, the
// affected unit and route tests, the server package and its unit and architecture tests, the
// generated-artifact check, Security and Release notes. Workflow lint runs for a workflow change.
const DRAFT_TIER = [
	"Build / Generated API",
	"Changes",
	"Quality / Extension",
	"Quality / Server",
	"Quality / Tooling and docs",
	"Quality / Tooling and docs tests",
	"Quality / Clean install",
	"Quality / Webapp",
	"Quality / Webapp Storybook build",
	"Quality / Webapp test report",
	"Quality / Webapp tests (1 of 3)",
	"Quality / Webapp tests (2 of 3)",
	"Quality / Webapp tests (3 of 3)",
	"Release notes",
	"Security",
	"Server package",
	"Server test classes",
	"Server tests / Architecture",
	"Server tests / Integration courses",
	"Server tests / Unit",
].toSorted();

/** What a layer of a stack leaves to its merge group, of the legs that a draft runs. */
const NOT_IN_A_LAYER = ["Server tests / Architecture"];

/** What a ready pull request adds: the shared suites that a draft leaves to its ready run. */
const READY_ONLY = [
	"Quality / Webapp Storybook build / Check affected story renders",
	"Quality / Webapp Storybook build / Check the generated assets",
	"Quality / Webapp stories (1 of 2)",
	"Quality / Webapp stories (2 of 2)",
	"Quality / Webapp Storybook build / Play selected stories in plain frames",
	"Server tests / Integration (review)",
];

/**
 * What `full-integration` adds: the numbered shards and the database tests. The merge group runs them on
 * the merged result, so a same-repository pull request leaves them to it. `ci:full`, a failed read and a
 * ready fork pull request run them.
 */
const FULL_INTEGRATION = [...databaseJobs(), ...numberedIntegrationJobs];

/** What `ci:full` adds to a ready pull request: the queue tier's browser suites and drills. */
const QUEUE_ONLY = [
	"Browser tests / Extension",
	"Browser tests / Webapp",
	"Build / PostgreSQL drills",
];

/** The legs of a ready layer of a stack that package, test or run the server. */
function layerServerLegs(change: Record<string, string>): string[] {
	return simulate({ draft: false, full: "false", layer: true }, change).legs.filter((leg) =>
		/^(?:Build|Browser tests|Images|Image publication|Server)\b/u.test(leg),
	);
}

/**
 * One tracked file for each distinct selection of filters. A sample path for each pattern would miss the
 * files that several patterns match and those that a pattern excludes.
 */
function trackedChanges(): Map<string, string> {
	return new Map(
		execFileSync("git", ["ls-files", "-z"], {
			encoding: "utf8",
			env: environmentWithoutGitRepository(),
			maxBuffer: 64 * 1024 * 1024,
		})
			.split("\0")
			.filter(Boolean)
			.map((file) => [JSON.stringify(filterOutputs([file])), file]),
	);
}

/** The tooling legs that run for `change`. */
function toolingLegs(
	change: Record<string, string>,
	event = "pull_request",
	pullRequest: Partial<PullRequest> = {},
): string[] {
	return simulate({ draft: false, full: "false", ...pullRequest }, change, event).legs.filter(
		(leg) => leg.includes("Tooling and docs"),
	);
}

void describe("ci-contract: draft tier", () => {
	void test("the change selects the server, the web app, the extension and nothing that installs an image", () => {
		for (const name of ["server", "webapp", "extension", "e2e", "extension-e2e", "tooling"]) {
			assert.equal(CHANGE[name], "true", name);
		}
		for (const name of ["kubernetes", "runtime-qualification", "migrations", "postgres-drill"]) {
			assert.equal(CHANGE[name], "false", name);
		}
	});

	void test("a draft runs exactly the draft tier, and a ready pull request adds the ready suites", () => {
		const draft = simulate({ draft: true, full: "false" });
		assert.equal(draft.outputs["draft-tier"], "true");
		assert.deepEqual(draft.legs, DRAFT_TIER);

		const ready = simulate({ draft: false, full: "false" });
		assert.equal(ready.outputs["draft-tier"], "false");
		assert.deepEqual(ready.legs, [...DRAFT_TIER, ...READY_ONLY].toSorted());
	});

	// A fork's author cannot add `ci:full`, so a ready fork pull request still runs the server suites
	// before a maintainer queues it.
	void test("a ready fork pull request runs the shards and the database tests, and a fork draft does not", () => {
		const ready = simulate({ draft: false, full: "false", fork: true });
		assert.equal(ready.outputs["full-integration"], "true");
		assert.deepEqual(
			FULL_INTEGRATION.filter((leg) => !ready.legs.includes(leg)),
			[],
		);
		const draft = simulate({ draft: true, full: "false", fork: true });
		assert.equal(draft.outputs["full-integration"], "false");
		assert.deepEqual(
			FULL_INTEGRATION.filter((leg) => draft.legs.includes(leg)),
			[],
		);
	});

	void test("a draft leaves the database tests and the drills of a migration to its ready run", () => {
		const change = filterOutputs([
			"server/application/src/main/resources/db/changelog/next/20260101000000.xml",
			"docker/postgres/Dockerfile",
		]);
		assert.equal(change.migrations, "true");
		assert.equal(change["postgres-drill"], "true");
		const heavy = [...databaseJobs(), "Build / PostgreSQL drills"];
		const draft = simulate({ draft: true, full: "false" }, change).legs;
		assert.ok(draft.includes("Build / Generated API"), "the migration chain is still replayed");
		assert.deepEqual(
			draft.filter((leg) => heavy.includes(leg)),
			[],
		);
		const ready = simulate({ draft: false, full: "false" }, change).legs;
		assert.deepEqual(
			ready.filter((leg) => heavy.includes(leg)),
			heavy,
		);
	});

	void test("a pull request whose only tooling paths are added or edited pending changesets skips the tooling tests", () => {
		const whole = ["Quality / Tooling and docs", "Quality / Tooling and docs tests"];
		const page = "webapp/src/components/practice/PracticeCard.tsx";
		const changeset = filterOutputs([".changeset/brave-owls-read.md"]);

		for (const pullRequest of [{}, { draft: true }, { layer: true }]) {
			for (const change of [changeset, filterOutputs([".changeset/brave-owls-read.md", page])]) {
				assert.deepEqual(toolingLegs(change, "pull_request", pullRequest), [
					"Quality / Tooling and docs",
				]);
			}
		}
		for (const file of [
			".changeset/README.md",
			".changeset/config.json",
			".changeset/pre/brave-owls-read.md",
			".migration/brave-owls-read.md",
			"docs/contributor/ci-cd.mdx",
			"scripts/check-affected.ts",
		]) {
			for (const change of [
				filterOutputs([file]),
				filterOutputs([file, ".changeset/brave-owls-read.md"]),
			]) {
				assert.deepEqual(toolingLegs(change), whole, file);
			}
		}
		// paths-filter reports a rename as a deletion and an addition, so the counts differ there too.
		assert.match(
			workflowSource,
			/^ {12}pending-changesets:\n {14}- added\|modified: '[^']+'\n {12}\S/mu,
		);
		assert.deepEqual(toolingLegs({ ...changeset, "pending-changesets_count": "0" }), whole);
		assert.deepEqual(toolingLegs({ tooling: "true" }), whole);
		// A push to `main` starts the quality legs only when it bumps the version.
		for (const event of ["merge_group", "push", "workflow_dispatch"]) {
			assert.deepEqual(toolingLegs(changeset, event, { versionBump: true }), whole, event);
		}
		assert.deepEqual(toolingLegs(changeset, "pull_request", { unnamedPath: true }), whole);
	});

	// The skip above is right only while no tooling test reads a pending changeset. The step takes the read
	// permission from these files, so such a test fails unless it handles the read error.
	void test(
		"the tooling tests run without read access to the pending changesets",
		{ skip: process.platform === "win32" ? "Windows has no POSIX file modes" : false },
		async (t) => {
			const quality = called.get("Quality");
			assert.ok(quality);
			const jobPath = ["jobs", "quality"];
			const name = "Hide the pending changesets from the tooling tests";
			// Only a tooling job with a shard runs the tests, and the step must stand before them.
			assert.equal(
				namedStep(quality, jobPath, name).get("if"),
				"env.QUALITY_LEG == 'tooling' && env.NODE_TEST_SHARD != ''",
			);
			const steps = quality.getIn([...jobPath, "steps"]);
			assert.ok(isSeq(steps));
			const names = steps.items.map((item) => (isMap(item) ? item.get("name") : undefined));
			assert.ok(names.indexOf(name) < names.indexOf("Quality gates"));
			const directory = await mkdtemp(path.join(tmpdir(), "pending-changesets-"));
			t.after(async () => rm(directory, { recursive: true, force: true }));
			await mkdir(path.join(directory, ".changeset/pre"), { recursive: true });
			const files = ["README.md", "a.md", "b.c.md", "config.json", "pre/d.md"].map(
				(file) => `.changeset/${file}`,
			);
			await Promise.all(files.map(async (file) => writeFile(path.join(directory, file), "text")));
			const run = spawnSync("bash", ["-e", "-c", runScript(quality, jobPath, name)], {
				cwd: directory,
				encoding: "utf8",
			});
			assert.equal(run.status, 0, run.stderr);
			for (const file of files) {
				const { mode } = await stat(path.join(directory, file));
				assert.equal(
					mode.toString(8).endsWith("000"),
					filterOutputs([file])["pending-changesets"] === "true",
					file,
				);
			}
		},
	);

	void test("`ci:full` on a draft runs the tests that it runs on a ready pull request", () => {
		const draft = simulate({ draft: true, full: "true" });
		assert.equal(draft.outputs["draft-tier"], "false");
		assert.deepEqual(
			draft.legs,
			[...DRAFT_TIER, ...READY_ONLY, ...FULL_INTEGRATION, ...QUEUE_ONLY].toSorted(),
		);
		assert.deepEqual(draft.legs, simulate({ draft: false, full: "true" }).legs);
	});

	void test("the live draft state decides, so a re-run after `ready_for_review` runs the ready tier", () => {
		const rerun = simulate({ draft: true, full: "false", liveDraft: false });
		assert.equal(rerun.outputs["draft-tier"], "false");
		assert.deepEqual(rerun.legs, simulate({ draft: false, full: "false" }).legs);
	});

	void test("a layer of a stack runs the quality legs, and for a server change the package, Generated API and Unit", () => {
		const light = DRAFT_TIER.filter((leg) => !NOT_IN_A_LAYER.includes(leg));
		for (const draft of [true, false]) {
			assert.deepEqual(simulate({ draft, full: "false", layer: true }).legs, light, String(draft));
		}
		// The migration exception belongs to the fast tier, so a layer with migrations alone keeps Unit.
		const migration = filterOutputs([
			"server/application/src/main/resources/db/changelog/next/20260101000000.xml",
		]);
		const serverLegs = [
			"Build / Generated API",
			"Server package",
			"Server test classes",
			"Server tests / Integration courses",
			"Server tests / Unit",
		];
		assert.deepEqual(layerServerLegs(migration), serverLegs);
		// The drills stay with the merge group, also when the layer changes what they read.
		const drill = {
			...filterOutputs(["server/application/src/main/java/de/tum/cit/aet/hephaestus/A.java"]),
			"postgres-drill": "true",
		};
		assert.deepEqual(layerServerLegs(drill), serverLegs);
		assert.deepEqual(
			layerServerLegs(filterOutputs(["webapp/src/components/practice/PracticeCard.tsx"])),
			[],
		);
		assert.deepEqual(layerServerLegs(filterOutputs([".github/workflows/ci-kubernetes.yml"])), []);
	});

	void test("`ci:full` on a layer runs the tests that it runs on a pull request into main", () => {
		assert.deepEqual(
			simulate({ draft: false, full: "true", layer: true }).legs,
			simulate({ draft: false, full: "true" }).legs,
		);
	});

	// The merge group is the only full gate, so every leg that a draft or a layer defers must run there.
	void test("a merge group runs every leg that a draft or a layer leaves to a later run", () => {
		const group = simulate({ draft: false, full: "false" }, CHANGE, "merge_group");
		assert.equal(group.outputs["draft-tier"], "false");
		assert.deepEqual(
			[...NOT_IN_A_LAYER, ...READY_ONLY, ...FULL_INTEGRATION, ...QUEUE_ONLY].filter(
				(leg) => !group.legs.includes(leg),
			),
			[],
		);
	});

	// Without the classes a selected suite fails. Classes that no suite reads only take a runner.
	void test("the test classes compile exactly when a suite that reads them runs", () => {
		const seen = new Set<boolean>();
		for (const file of trackedChanges().values()) {
			const change = filterOutputs([file]);
			for (const [pullRequest, event] of [
				[{ draft: false, full: "false" }, "merge_group"],
				[{ draft: false, full: "false" }, "pull_request"],
				[{ draft: true, full: "false" }, "pull_request"],
				[{ draft: false, full: "true" }, "pull_request"],
				[{ draft: false, full: "false", layer: true }, "pull_request"],
				[{ draft: false, full: "false", fork: true }, "pull_request"],
				[{ draft: true, full: "false", fork: true }, "pull_request"],
				[{ draft: false, full: "false" }, "workflow_dispatch"],
				[{ draft: false, full: "false" }, "push"],
				[{ draft: false, full: "false", versionBump: true }, "push"],
				[{ draft: false, full: "false", unnamedPath: true }, "merge_group"],
				[{ draft: false, full: "false", unnamedPath: true }, "pull_request"],
			] as const) {
				const { legs } = simulate(pullRequest, change, event);
				const reads = legs.some((leg) =>
					/^(?:Server tests \/|Build \/ Database migrations \()/u.test(leg),
				);
				seen.add(reads);
				assert.equal(
					legs.includes("Server test classes"),
					reads,
					JSON.stringify({ file, pullRequest, event, legs }),
				);
			}
		}
		assert.equal(seen.size, 2);
	});

	// The gate fails a merge group whose selected stage skipped, so its list must not name a stage that the
	// stage's own condition skips for the same change.
	void test("a merge group whose stages all pass is green for a change to any tracked file", async () => {
		const verdict = runScript(cicd, ["jobs", "all-ci-passed"], "Evaluate CI results");
		const gated = needsOf(cicd, "all-ci-passed");
		const changes = trackedChanges();
		assert.ok(changes.size > 10);
		// Between selections only the script and `NEEDS` differ, so the step runs once for each distinct pair.
		// The expected status is part of the key: one pair with two expectations must fail.
		const steps = new Map<
			string,
			{ file: string; script: string; needs: string; status: string }
		>();
		for (const file of changes.values()) {
			const group = simulate({ draft: false, full: "false" }, filterOutputs([file]), "merge_group");
			const passed = Object.fromEntries(gated.map((name) => [name, group.results[name] ?? ""]));
			const add = (results: typeof passed, status: string) => {
				const script = render(verdict, results, group.outputs, { event: "merge_group" });
				const needs = JSON.stringify(jobsOf(results));
				steps.set(JSON.stringify([script, needs, status]), { file, script, needs, status });
			};
			add(passed, "success");
			// The suites cannot run without the test classes, so a group that selects them needs that job too.
			if (passed["server-test-classes"] === "success") {
				add({ ...passed, "server-test-classes": "skipped" }, "failure");
			}
		}
		for (const { file, script, needs, status } of steps.values()) {
			const run = await runStep(script, { NEEDS: needs, MERGE_GROUP: "true" });
			assert.deepEqual(run.outputs, { status }, `${file}: ${run.diagnosis}`);
		}
		assert.ok([...steps.values()].some(({ status }) => status === "failure"));
	});

	void test("a failed pull-request read leaves the draft tier for the fuller tier", () => {
		const unread = simulate({ draft: true, full: "false", readFailed: true });
		assert.equal(unread.outputs["draft-tier"], "false");
		assert.equal(unread.outputs["full-integration"], "true");
		assert.deepEqual(
			unread.legs,
			[...DRAFT_TIER, ...READY_ONLY, ...FULL_INTEGRATION, ...QUEUE_ONLY].toSorted(),
		);
	});

	// The other tests supply what the opt-in step wrote, so this one runs the step: without its `draft`
	// output every draft would quietly run the full tier.
	void test(
		"the opt-in step reads the live draft state from the pull request",
		{ skip: !bashRunsRunnerSteps() },
		async () => {
			const script = runScript(cicd, ["jobs", "detect-changes"], "Read the opt-in labels");
			for (const draft of [true, false]) {
				const run = await runStep(`gh() { printf '%s' "$PULL_REQUEST"; }\n${script}`, {
					PULL_REQUEST: JSON.stringify({ draft, labels: [], base: { ref: "main" } }),
					GITHUB_REPOSITORY: "hephaestus-build/Hephaestus",
					PR_NUMBER: "1",
					DEFAULT_BRANCH: "main",
					RELEASE_CANDIDATE: "false",
				});
				assert.equal(run.failed, false, run.diagnosis);
				assert.deepEqual(run.outputs, optIn({ draft, full: "false" }));
			}
		},
	);

	void test(
		"only the draft of this repository's integration branch into main leaves the migration order for later",
		{ skip: !bashRunsRunnerSteps() },
		async () => {
			const script = runScript(cicd, ["jobs", "detect-changes"], "Read the opt-in labels");
			const own = "hephaestus-build/Hephaestus";
			for (const [draft, base, head, repository, order] of [
				[true, "main", "integration/one", own, "later"],
				[false, "main", "integration/one", own, undefined],
				[true, "main", "feat/one", own, undefined],
				[true, "main", "integration/one", "someone/fork", undefined],
				[true, "integration/one", "integration/two", own, undefined],
			] as const) {
				const run = await runStep(`gh() { printf '%s' "$PULL_REQUEST"; }\n${script}`, {
					PULL_REQUEST: JSON.stringify({
						draft,
						labels: [],
						base: { ref: base, repo: { full_name: own } },
						head: { ref: head, repo: { full_name: repository } },
					}),
					GITHUB_REPOSITORY: own,
					PR_NUMBER: "1",
					DEFAULT_BRANCH: "main",
					RELEASE_CANDIDATE: "false",
				});
				assert.equal(run.failed, false, run.diagnosis);
				assert.equal(
					run.outputs["migration-order"],
					order,
					JSON.stringify([draft, base, head, repository]),
				);
			}
		},
	);

	void test(
		"a draft skips only the migration order against main, says so, and the ready run and the merge group check it",
		{ skip: !bashRunsRunnerSteps() },
		async (context) => {
			const scan = parseDocument(await readFile(".github/workflows/ci-security-scan.yml", "utf8"));
			const changes = ["jobs", "detect-changes"];
			const against = namedStep(cicd, changes, "Check migration order against current main");
			const skipped = namedStep(
				cicd,
				changes,
				"Migration order against main was not checked in this draft",
			);
			const guard = namedStep(scan, ["jobs", "security-scan"], "Changelog immutability guard");
			const cwd = await mkdtemp(path.join(tmpdir(), "draft-order-"));
			context.after(async () => rm(cwd, { recursive: true, force: true }));
			const env = environmentForGitFixture({
				GIT_AUTHOR_NAME: "Fixture",
				GIT_AUTHOR_EMAIL: "fixture@example.com",
				GIT_COMMITTER_NAME: "Fixture",
				GIT_COMMITTER_EMAIL: "fixture@example.com",
			});
			const git = (...args: string[]) =>
				execFileSync("git", args, { cwd, env, encoding: "utf8" }).trim();
			const add = async (name: string, content = name) => {
				await writeFile(
					path.join(cwd, migrationFile(name)),
					`<databaseChangeLog><!-- ${content} --></databaseChangeLog>\n`,
				);
				git("add", ".");
				git("commit", "-qm", name);
				return git("rev-parse", "HEAD");
			};
			git("init", "-q", "--initial-branch=main");
			git("remote", "add", "origin", ".");
			await mkdir(path.join(cwd, NEXT_CHANGELOG_DIRECTORY), { recursive: true });
			await writeFile(
				path.join(cwd, "server/application/src/main/resources/db/master.xml"),
				'<databaseChangeLog><includeAll path="./changelog/next" relativeToChangelogFile="true" errorIfMissingOrEmpty="false" endsWithFilter=".xml" maxDepth="1"/></databaseChangeLog>\n',
			);
			await add("01-released");
			git("switch", "-qc", "integration/one");
			await add("03-planted");
			git("switch", "-q", "main");
			const main = await add("05-main");
			git("switch", "-q", "integration/one");
			git("merge", "-q", "--no-edit", "main");

			/** Runs the steps that the event selects, and returns whether they pass and what they say. */
			const verdict = (event: string, order: string) => {
				const expressions = {
					github: {
						event_name: event,
						event: {
							pull_request: { head: { sha: git("rev-parse", "HEAD") }, base: { sha: main } },
						},
					},
					steps: { opt_in: { outputs: { "migration-order": order } } },
					needs: { "detect-changes": { outputs: { "migration-order": order } } },
				};
				const selected = [against, skipped].filter(
					(item) => expandExpressions(`\${{ ${String(item.get("if"))} }}`, expressions) === "true",
				);
				assert.equal(selected.length, 1, "exactly one of the two steps runs");
				const within = {
					...expressions,
					inputs: {
						"skip-migration-order": expandExpressions(
							cicd.getIn(["jobs", "Security", "with", "skip-migration-order"]),
							expressions,
						),
					},
					steps: {
						...expressions.steps,
						group_base: { outputs: { sha: main } },
						baseline: { outputs: { base: main } },
					},
				};
				const runs = [...selected, guard].map((item) =>
					spawnSync(
						"bash",
						[
							"-ec",
							String(item.get("run")).replaceAll(
								/scripts\/[\w-]+\.ts/gu,
								(script) => `"${path.resolve(script)}"`,
							),
						],
						{
							cwd,
							encoding: "utf8",
							env: {
								...env,
								...Object.fromEntries(
									Object.entries(asRecord(asRecord(item.toJSON(), "step").env, "env")).map(
										([name, value]) => [name, expandExpressions(value, within)],
									),
								),
							},
						},
					),
				);
				return runs.map(({ status, stdout, stderr }) => ({
					passed: status === 0,
					said: stdout + stderr,
				}));
			};
			for (const { passed, said } of verdict("pull_request", "later")) {
				assert.equal(passed, true, said);
				assert.match(said, /::warning title=Migration order not checked::/u);
			}
			for (const event of ["pull_request", "merge_group"]) {
				for (const { passed, said } of verdict(event, "")) {
					assert.equal(passed, false, `${event}: ${said}`);
					assert.match(said, /03-planted/u);
					assert.doesNotMatch(said, /::warning/u);
				}
			}
			// The merge group checks also when the output says otherwise.
			assert.ok(verdict("merge_group", "later").every(({ passed }) => !passed));

			const inside = () => verdict("pull_request", "later")[0];
			await add("06-later");
			assert.equal(inside()?.passed, true, inside()?.said);
			// A later push does not hide a wrong order, and a rename repairs it.
			await add("02-early");
			git("commit", "--allow-empty", "-qm", "a push without a migration");
			assert.equal(inside()?.passed, false, "a file before the branch's own is refused in a draft");
			assert.match(
				inside()?.said ?? "",
				/02-early\.xml came in with .* must sort after \S*06-later/u,
			);
			git("mv", migrationFile("02-early"), migrationFile("07-early"));
			git("commit", "-qm", "rename");
			assert.equal(inside()?.passed, true, inside()?.said);
			// Two pull requests that were each in order merge the wrong way round: the branch has no merge queue.
			git("switch", "-qc", "first");
			await add("08-first");
			git("switch", "-qc", "second", "integration/one");
			await add("09-second");
			git("switch", "-q", "integration/one");
			git("merge", "-q", "--no-ff", "--no-edit", "second");
			assert.equal(inside()?.passed, true, inside()?.said);
			git("merge", "-q", "--no-ff", "--no-edit", "first");
			assert.match(inside()?.said ?? "", /08-first\.xml came in with/u);
			git("reset", "-q", "--hard", "HEAD^");

			await add("01-released", "edited");
			const edited = verdict("pull_request", "later")[1];
			assert.equal(edited?.passed, false, "a draft cannot change a released migration");
			assert.match(edited.said, /Released migration changed/u);
		},
	);

	void test(
		"only a stacked layer runs the light tier, and an integration branch is no layer",
		{ skip: !bashRunsRunnerSteps() },
		async () => {
			const script = runScript(cicd, ["jobs", "detect-changes"], "Read the opt-in labels");
			for (const [base, labels, releaseCandidate, light] of [
				["main", [], "false", "false"],
				["integration/practice-workflows", [], "false", "false"],
				["integration", [], "false", "true"],
				["feat/integration/layer", [], "false", "true"],
				["feat/layer", [], "false", "true"],
				["feat/layer", ["ci:full"], "false", "false"],
				["feat/layer", [], "true", "false"],
			] as const) {
				const run = await runStep(`gh() { printf '%s' "$PULL_REQUEST"; }\n${script}`, {
					PULL_REQUEST: JSON.stringify({
						draft: false,
						labels: labels.map((name) => ({ name })),
						base: { ref: base },
					}),
					GITHUB_REPOSITORY: "hephaestus-build/Hephaestus",
					PR_NUMBER: "1",
					DEFAULT_BRANCH: "main",
					RELEASE_CANDIDATE: releaseCandidate,
				});
				assert.equal(run.failed, false, run.diagnosis);
				assert.equal(run.outputs.light, light, JSON.stringify([base, labels, releaseCandidate]));
			}
		},
	);

	void test("a run into an integration branch aliases no image of main", () => {
		const alias = namedStep(
			cicd,
			["jobs", "detect-changes"],
			"Resolve the commit unchanged images are aliased from",
		).get("if");
		const integration = "integration/practice-workflows";
		// The base that the run read, and the one in the event: a re-run replays the event, and a read can fail.
		for (const [event, read, inEvent, resolves] of [
			["pull_request", "main", "main", "true"],
			["pull_request", "feat/layer", "feat/layer", "true"],
			["pull_request", "integration-notes", "integration-notes", "true"],
			["pull_request", integration, integration, "false"],
			["pull_request", integration, "feat/layer", "false"],
			["pull_request", "main", integration, "true"],
			["pull_request", "", integration, "false"],
			["merge_group", "", "", "true"],
			["push", "", "", "false"],
		] as const) {
			const context = {
				github: { event_name: event, event: { pull_request: { base: { ref: inEvent } } } },
				steps: { opt_in: { outputs: read === "" ? {} : { base: read } } },
			};
			assert.equal(
				expandExpressions(`\${{ ${String(alias)} }}`, context),
				resolves,
				JSON.stringify([event, read, inEvent]),
			);
		}
	});

	// One draft decision: `draft-tier`, the fork clause in `full-integration` and the record step that the
	// latency report reads must agree on every read, because outputs cannot read each other. A
	// same-repository pull request runs the shards only for `ci:full`, a failed read or a release candidate.
	void test("the draft decision has one shape in every place that reads it", () => {
		const outputs = cicd.getIn(["jobs", "detect-changes", "outputs"]);
		assert.ok(isMap(outputs));
		const record = namedStep(cicd, ["jobs", "detect-changes"], DRAFT_TIER_STEP).get("if");
		for (const event of ["pull_request", "merge_group", "push", "workflow_dispatch"]) {
			for (const draft of ["true", "false", undefined]) {
				for (const full of ["true", "false", undefined]) {
					for (const candidate of ["true", "false"]) {
						const steps = {
							opt_in: {
								outputs: {
									light: "false",
									...(draft === undefined ? {} : { draft }),
									...(full === undefined ? {} : { full }),
								},
							},
							release_candidate: { outputs: { "release-candidate": candidate } },
						};
						const label = JSON.stringify({ event, draft, full, candidate });
						const tier = evaluate(outputs.get("draft-tier"), event, steps);
						assert.equal(
							tier,
							String(
								event === "pull_request" &&
									draft === "true" &&
									full === "false" &&
									candidate === "false",
							),
							label,
						);
						assert.equal(evaluate(record, event, steps), tier, `record: ${label}`);
						assert.equal(
							evaluate(outputs.get("full-integration"), event, steps, true),
							String(tier !== "true"),
							`fork full integration: ${label}`,
						);
						assert.equal(
							evaluate(outputs.get("full-integration"), event, steps),
							String(event !== "pull_request" || full !== "false" || candidate === "true"),
							`full integration: ${label}`,
						);
					}
				}
			}
		}
	});

	void test("a ready run skips the legs that its draft run passed, and runs the rest", () => {
		const draft = simulate({ draft: true, full: "false" });
		const verified = REUSABLE_LEGS.filter((leg) => draft.legs.includes(leg));
		const ready = simulate({ draft: false, full: "false", verified });
		assert.deepEqual(
			ready.legs,
			[
				"Changes",
				"Quality / Webapp Storybook build",
				"Release notes",
				"Security",
				"Server package",
				"Server test classes",
				"Server tests / Integration courses",
				...READY_ONLY,
			].toSorted(),
		);
	});

	// One leg at a time, with every path filter selected, so each condition names its own leg and no other.
	void test("each reusable leg runs in a draft and skips only for its own name", () => {
		const everything = Object.fromEntries(Object.keys(filters).map((name) => [name, "true"]));
		const draft = simulate({ draft: true, full: "false" }, everything).legs;
		const ready = simulate({ draft: false, full: "false" }, everything).legs;
		for (const leg of REUSABLE_LEGS) {
			assert.ok(draft.includes(leg), `a draft runs ${leg}`);
			assert.deepEqual(
				simulate({ draft: false, full: "false", verified: [leg] }, everything).legs,
				ready.filter((name) => name !== leg),
				leg,
			);
		}
	});

	// A leg that reads the tier or the event does other work in the ready run, so its draft run proves less.
	// The merge commit fixes the base commit. The light tier may select a leg: neither a draft run nor a
	// ready run of a stacked layer is reused.
	void test("no reusable leg reads the pull request, the event's action or a fuller tier", () => {
		const jobs = [cicd, ...called.values()].flatMap((workflow) => {
			const declared = workflow.get("jobs");
			assert.ok(isMap(declared));
			const caller = [...called].find(([, document]) => document === workflow)?.[0];
			const prefix =
				caller === undefined
					? ""
					: `${asString(cicd.getIn(["jobs", caller, "name"]) ?? caller, caller)} / `;
			return Object.values(asRecord(declared.toJSON(), "jobs")).map((value) => {
				const job = asRecord(value, "job");
				return { leg: `${prefix}${String(job.name)}`, job };
			});
		});
		for (const leg of REUSABLE_LEGS) {
			const found = jobs.filter((entry) => entry.leg === leg);
			assert.equal(found.length, 1, leg);
			assert.doesNotMatch(
				JSON.stringify(found[0]?.job).replaceAll("github.event.pull_request.base.sha", ""),
				/(?:draft|queue|database)[_-]tier|full[_-]integration|github\.event\b/u,
				leg,
			);
		}
	});

	void test("only the first attempt of a same-repository ready run looks for a draft run", () => {
		const find = namedStep(
			cicd,
			["jobs", "detect-changes"],
			"Find the draft run of this merge commit",
		);
		assert.equal(find.get("continue-on-error"), true, "a failed lookup repeats every leg");
		assert.equal(find.get("id"), "draft_run");
		assert.equal(find.get("run"), "node scripts/resolve-draft-run.ts");
		assert.equal(find.getIn(["env", "GH_TOKEN"]), `\${{ github.token }}`);
		assert.equal(find.getIn(["env", "HEAD_SHA"]), `\${{ github.event.pull_request.head.sha }}`);
		const reused = namedStep(cicd, ["jobs", "detect-changes"], REUSED_DRAFT_STEP).get("if");
		for (const outputs of [{}, { legs: '["Server tests / Unit"]' }]) {
			const steps = { draft_run: { outputs } };
			assert.equal(evaluate(reused, "pull_request", steps), String("legs" in outputs));
		}
		const record = namedStep(
			cicd,
			["jobs", "detect-changes"],
			draftRecord(`\${{ github.sha }}`),
		).get("if");
		assert.equal(draftRunStep(find.get("if"), {}), true);
		const doubts: Partial<typeof READY_EVENT>[] = [
			{ event: "merge_group" },
			{ action: "synchronize" },
			{ action: "reopened" },
			{ attempt: 2 },
			{ head: "contributor/Hephaestus" },
			{ draft: "true" },
			{ draft: "unread" },
			{ full: "true" },
			{ full: "unread" },
			{ light: "true" },
			{ candidate: "true" },
		];
		for (const change of doubts) {
			assert.equal(draftRunStep(find.get("if"), change), false, JSON.stringify(change));
		}

		const draft = { action: "synchronize", draft: "true" };
		assert.equal(draftRunStep(record, draft), true);
		const unrecorded: Partial<typeof READY_EVENT>[] = [
			{ event: "merge_group" },
			{ draft: "false" },
			{ draft: "unread" },
			{ full: "true" },
			{ full: "unread" },
			{ light: "true" },
			{ candidate: "true" },
			{ renameOnly: "true" },
		];
		for (const change of unrecorded) {
			assert.equal(draftRunStep(record, { ...draft, ...change }), false, JSON.stringify(change));
		}
	});

	void test(
		"the CI Status Gate passes a ready run whose legs its draft run passed",
		{ skip: !bashRunsRunnerSteps() },
		async () => {
			const ready = simulate({ draft: false, full: "false", verified: REUSABLE_LEGS });
			const results = Object.fromEntries(
				needsOf(cicd, "all-ci-passed").map((name) => [name, ready.results[name] ?? ""]),
			);
			assert.equal(results.Security, "success");
			const run = await runStep(
				render(
					runScript(cicd, ["jobs", "all-ci-passed"], "Evaluate CI results"),
					results,
					ready.outputs,
				),
				{ NEEDS: JSON.stringify(jobsOf(results)), MERGE_GROUP: "false" },
			);
			assert.equal(run.failed, false, run.diagnosis);
			assert.equal(run.outputs.status, "success");
		},
	);

	void test(
		"the CI Status Gate passes a draft whose selected legs passed",
		{ skip: !bashRunsRunnerSteps() },
		async () => {
			const draft = simulate({ draft: true, full: "false" });
			const needed = needsOf(cicd, "all-ci-passed");
			const results = Object.fromEntries(needed.map((name) => [name, draft.results[name] ?? ""]));
			for (const [name, result] of Object.entries(results)) {
				assert.ok(result === "success" || result === "skipped", `${name}: ${result}`);
			}
			assert.equal(results.Test, "success", "the draft runs its server unit tests");
			const run = await runStep(
				render(
					runScript(cicd, ["jobs", "all-ci-passed"], "Evaluate CI results"),
					results,
					draft.outputs,
				),
				{ NEEDS: JSON.stringify(jobsOf(results)), MERGE_GROUP: "false" },
			);
			assert.equal(run.failed, false, run.diagnosis);
			assert.equal(run.outputs.status, "success");
		},
	);

	void test(
		"the CI Status Gate asks a pull request for the Kubernetes stage only when it built its images",
		{ skip: !bashRunsRunnerSteps() },
		async () => {
			const verdict = runScript(cicd, ["jobs", "all-ci-passed"], "Evaluate CI results");
			const change = filterOutputs(["deploy/chart/hephaestus/templates/postgresql.yaml"]);
			assert.equal(change.kubernetes, "true");
			const gate = async (
				{ outputs, results }: ReturnType<typeof simulate>,
				changed: Record<string, string> = {},
			) => {
				const judged = Object.fromEntries(
					needsOf(cicd, "all-ci-passed").map((name) => [name, results[name] ?? ""]),
				);
				const all = { ...judged, ...changed };
				const run = await runStep(render(verdict, all, outputs), {
					NEEDS: JSON.stringify(jobsOf(all)),
					MERGE_GROUP: "false",
				});
				return run.outputs.status;
			};
			const ready = simulate({ draft: false, full: "false" }, change);
			assert.equal(ready.results.Kubernetes, "success");
			assert.equal(await gate(ready), "success");
			assert.equal(await gate(ready, { Kubernetes: "skipped" }), "failure");
			// The stage skips itself when the build gave no digest of the server image. The gate then refuses the run.
			const withoutServer = jobRuns(cicd, "Kubernetes", "pull_request", {
				"detect-changes": { result: "success", outputs: ready.outputs },
				"Image-build": {
					result: "success",
					outputs: { "amd64-digests": '{"runtime":"sha256:a"}' },
				},
			});
			assert.equal(withoutServer, false);
			for (const [name, pullRequest] of Object.entries({
				fork: { draft: false, full: "false", fork: true },
				draft: { draft: true, full: "false" },
				"light layer": { draft: false, full: "false", layer: true },
			} satisfies Record<string, PullRequest>)) {
				const run = simulate(pullRequest, change);
				assert.equal(run.outputs.kubernetes, "true", name);
				assert.equal(run.results.Kubernetes, "skipped", name);
				assert.equal(await gate(run), "success", name);
			}
		},
	);
});
