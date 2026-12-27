import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { existsSync } from "node:fs";
import { chmod, mkdir, mkdtemp, readdir, readFile, rm, writeFile } from "node:fs/promises";
import { devNull, tmpdir } from "node:os";
import path from "node:path";
import { describe, test } from "node:test";
import { runInNewContext } from "node:vm";
import { data, Evaluator, Lexer, Parser } from "@actions/expressions";
import { minimatch } from "minimatch";
import { isMap, isScalar, isSeq, parse, visit } from "yaml";
import {
	ACTIONS_WRITE_GRANTS,
	bashRunsRunnerSteps,
	CANCEL_WORKFLOW,
	CI_ONLY_GATES,
	clusterLegs,
	clusterMatrix,
	evaluateLeg,
	evaluateTierOutput,
	expandExpressions,
	gates,
	integrationShards,
	invokedTasks,
	isCancelWorker,
	job,
	jobRuns,
	jobsOf,
	LEGS_BESIDE_SECURITY,
	namedStep,
	needsClosure,
	needsOf,
	OUTPUTS_BY_STAGE,
	parseDocument,
	pathFilter,
	posixGlob,
	PUBLISHED_IMAGE_LEGS,
	readSources,
	render,
	REPLACEABLE_MAIN_RUNS,
	runnerStepsOnly,
	runScript,
	runStep,
	SERVER_TIERS,
	serverShards,
	simulateRun,
	step,
	stepInputs,
	taskClosure,
	UNCANCELLED_PULL_REQUEST_RUNS,
	validationConcurrencyScopes,
	versionBranch,
	workflowSources,
	writesActions,
	hasWorkflowTrigger,
	databaseWorkers,
} from "./ci-contract-support.ts";
import { parseInventory } from "./commit-image-lock.ts";
import { NEXT_CHANGELOG_DIRECTORY } from "./lib/changelog.ts";
import { isSet } from "./lib/env.ts";
import { environmentForGitFixture } from "./lib/git-environment.ts";
import { committedShards, databaseJobs } from "./lib/integration-durations.ts";
import { asArray, asRecord, asString, asStringArray, at as valueAt, isRecord } from "./lib/json.ts";
import { commandsOf, loadTasks } from "./lib/task-graph.ts";
import { QUEUE_TIER_JOBS, QUEUE_TIER_STEP } from "./report-ci-latency.ts";
import { resolveAliasBase } from "./resolve-alias-base.ts";

const migrationFile = (name: string) => `${NEXT_CHANGELOG_DIRECTORY}/202611260000${name}.xml`;

void test("PR and enqueue checks reject stale migration names before the downstream jobs", async (context) => {
	const workflow = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
	const order = namedStep(
		workflow,
		["jobs", "detect-changes"],
		"Check migration order against current main",
	);
	const cwd = await mkdtemp(path.join(tmpdir(), "migration-order-"));
	context.after(async () => rm(cwd, { recursive: true, force: true }));
	const env = environmentForGitFixture({
		GIT_AUTHOR_NAME: "Fixture",
		GIT_AUTHOR_EMAIL: "fixture@example.com",
		GIT_COMMITTER_NAME: "Fixture",
		GIT_COMMITTER_EMAIL: "fixture@example.com",
	});
	const git = (...args: string[]) => {
		const result = spawnSync("git", args, { cwd, env, encoding: "utf8" });
		assert.equal(result.status, 0, result.stderr);
		return result.stdout.trim();
	};
	const add = async (file: string) => {
		await writeFile(path.join(cwd, file), "<databaseChangeLog/>\n");
		git("add", file);
		git("commit", "-qm", file);
		return git("rev-parse", "HEAD");
	};
	const check = (event: Record<string, unknown>, eventName: string, base = "") => {
		const github = { event_name: eventName, event };
		const steps = {
			group_base: { outputs: { sha: git("merge-base", "main", "HEAD") } },
			opt_in: { outputs: { base } },
		};
		const expressions = { github, steps };
		assert.equal(expandExpressions(`\${{ ${String(order.get("if"))} }}`, expressions), "true");
		const variables = {
			...env,
			EVENT_BASE: expandExpressions(order.getIn(["env", "EVENT_BASE"]), expressions),
			QUEUE_PARENT: expandExpressions(order.getIn(["env", "QUEUE_PARENT"]), expressions),
			PR_BASE_REF: expandExpressions(order.getIn(["env", "PR_BASE_REF"]), expressions),
			ORDER_SCRIPT: path.resolve("scripts/reorder-migrations.ts"),
		};
		return spawnSync(
			"bash",
			[
				"-ec",
				String(order.get("run")).replaceAll("scripts/reorder-migrations.ts", '"$ORDER_SCRIPT"'),
			],
			{
				cwd,
				env: variables,
				encoding: "utf8",
			},
		);
	};
	git("init", "-q", "--initial-branch=main");
	git("remote", "add", "origin", ".");
	await mkdir(path.join(cwd, NEXT_CHANGELOG_DIRECTORY), { recursive: true });
	const originalMain = await add(migrationFile("01-base"));
	await add(migrationFile("03-main"));
	git("update-ref", "refs/remotes/origin/main", originalMain);
	git("switch", "-qc", "pr", originalMain);
	const older = migrationFile("02-pr");
	await add(older);
	const pr = { pull_request: { base: { sha: originalMain } } };
	const rejectedPR = check(pr, "pull_request");
	assert.equal(rejectedPR.status, 1, rejectedPR.stderr);
	assert.ok(
		rejectedPR.stderr.includes(`git mv -- ${older} ${migrationFile("04-pr")}`),
		rejectedPR.stderr,
	);
	git("mv", older, migrationFile("04-pr"));
	git("commit", "-qm", "rename");
	assert.equal(check(pr, "pull_request").status, 0);

	// Main has 03 now. Only an integration branch that the pull request names as its base sets another order.
	git("switch", "-qc", "integration/one", originalMain);
	const integrated = await add(migrationFile("01-integrated"));
	git("switch", "-qc", "into-integration");
	await add(migrationFile("02-late-enough"));
	const into = (ref: string) =>
		// A re-run after a retarget has the old base in its event, so only the live base may count.
		check(
			{ pull_request: { base: { sha: integrated, ref: "integration/one" } } },
			"pull_request",
			ref,
		);
	const accepted = into("integration/one");
	assert.equal(accepted.status, 0, accepted.stderr);
	assert.match(accepted.stdout, /compared with origin\/integration\/one\./u);
	for (const ref of ["main", "feat/layer-below", ""]) {
		const refused = into(ref);
		assert.equal(refused.status, 1, refused.stdout);
		assert.match(refused.stdout, /compared with origin\/main\./u);
	}
	await add(migrationFile("01-early"));
	const early = into("integration/one");
	assert.equal(early.status, 1, early.stdout);
	assert.ok(early.stderr.includes("latest migration on origin/integration/one."), early.stderr);

	git("switch", "-qc", "queue", "main");
	const ahead = await add(migrationFile("05-ahead"));
	await add(migrationFile("04-pr"));
	const rejectedQueue = check({ merge_group: { base_sha: ahead } }, "merge_group");
	assert.equal(rejectedQueue.status, 1, rejectedQueue.stderr);
	assert.ok(
		rejectedQueue.stderr.includes(`git mv -- ${migrationFile("04-pr")} ${migrationFile("06-pr")}`),
		rejectedQueue.stderr,
	);

	git("switch", "-qc", "stale-queue", originalMain);
	const staleFile = migrationFile("02-ahead");
	const staleAhead = await add(staleFile);
	git("commit", "--allow-empty", "-qm", "next queue entry adds no migrations");
	const rejectedStaleQueue = check({ merge_group: { base_sha: staleAhead } }, "merge_group");
	assert.equal(
		rejectedStaleQueue.status,
		1,
		"the passing queue entry would merge the stale migration from the entry ahead of it",
	);
	assert.ok(
		rejectedStaleQueue.stderr.includes(`git mv -- ${staleFile} ${migrationFile("04-ahead")}`),
		rejectedStaleQueue.stderr,
	);
});

/** The jobs that resolve images by name, each with the digests that its step gets. */
const resolversOf = (document: ReturnType<typeof parseDocument>) =>
	Object.entries(asRecord(asRecord(document.toJSON(), "workflow").jobs, "jobs")).flatMap(
		([key, definition]) =>
			asArray(asRecord(definition, key).steps ?? [], "steps")
				.map((item) => asRecord(item, "step"))
				.filter((item) =>
					/node scripts\/resolve-release-(?:upgrade-)?images\.ts/u.test(String(item.run)),
				)
				.map((item) => [key, asRecord(item.env, "env").BUILT_IMAGES] as const),
	);

void describe("ci-contract: merge-queue", () => {
	void test("every local gate runs in a workflow, and every CI gate is a local gate", async () => {
		const tasks = await loadTasks();
		const local = taskClosure(tasks, ["quality"]);
		const ciRoots = new Set<string>();
		for (const [file, source] of await workflowSources()) {
			const jobs = parseDocument(source).get("jobs");
			if (!isMap(jobs)) {
				continue;
			}
			for (const entry of jobs.items) {
				if (!isMap(entry.value)) {
					continue;
				}
				for (const name of invokedTasks(entry.value)) {
					assert.ok(name in tasks, `${file} runs ${name}, which is not a task`);
					ciRoots.add(name);
				}
			}
		}
		const ci = taskClosure(tasks, ciRoots);
		// A group has no command: its members are judged one by one. Build → Generated API runs the
		// classification script itself, on the spec that it generated.
		assert.deepEqual(
			gates(local).filter(
				(gate) =>
					!ci.has(gate) &&
					commandsOf(tasks[gate]).length > 0 &&
					gate !== "gate:api-operation-classification",
			),
			[],
		);
		assert.deepEqual(
			gates(ci).filter((gate) => !local.has(gate) && !CI_ONLY_GATES.has(gate)),
			[],
		);
		assert.deepEqual(
			[...CI_ONLY_GATES].filter((gate) => !ci.has(gate)),
			[],
			"every CI-only gate must run in CI",
		);
	});

	void test("a pull request runs the fast tier, and every other event also runs the queue tier", async () => {
		const orchestratorSource = await readFile(".github/workflows/cicd.yml", "utf8");
		const orchestrator = parseDocument(orchestratorSource);
		const decision = String(
			orchestrator.getIn(["jobs", "detect-changes", "outputs", "queue-tier"]),
		);
		// `full` is the live label read; undefined is a read that failed and wrote no output.
		for (const [event, full, queue] of [
			["pull_request", "false", "false"],
			["pull_request", "true", "true"],
			["pull_request", undefined, "true"],
			["merge_group", undefined, "true"],
			["push", undefined, "true"],
			["workflow_dispatch", undefined, "true"],
		] as const) {
			const label = full ?? "unreadable";
			assert.equal(
				evaluateTierOutput(decision, event, { full }),
				queue,
				`${event} with ci:full ${label}`,
			);
		}
		// A layer of a stack runs the light tier: no queue tier, even when its inputs changed.
		assert.equal(
			evaluateTierOutput(decision, "pull_request", {
				full: "false",
				light: "true",
				filter: { migrations: "true" },
			}),
			"false",
		);
		const tests = String(orchestrator.getIn(["jobs", "detect-changes", "outputs", "server-tests"]));
		assert.equal(
			evaluateTierOutput(tests, "pull_request", {
				light: "true",
				filter: { server: "true" },
			}),
			"true",
		);
		assert.equal(
			evaluateTierOutput(tests, "pull_request", {
				light: "false",
				filter: { server: "true" },
			}),
			"true",
		);
		const changed = String(
			orchestrator.getIn(["jobs", "detect-changes", "outputs", "server-changed"]),
		);
		for (const [filter, expected] of [
			[{ server: "true" }, "true"],
			[{ "test-config": "true" }, "true"],
			[{ docs: "true" }, "false"],
		] as const) {
			assert.equal(
				evaluateTierOutput(changed, "pull_request", { light: "true", filter }),
				expected,
				`server change, ${JSON.stringify(filter)}`,
			);
		}
		assert.match(changed, / \|\| steps\.unnamed_paths\.outputs\.found == 'true' \}\}$/u);
		// A same-repository pull request leaves the numbered shards to its merge group, which runs them on
		// the merged result. `ci:full`, a failed read or a release candidate selects them. A ready fork pull
		// request runs them, because its author cannot add `ci:full`. A layer of a stack runs neither.
		// The draft state is the live read, so a payload that still says draft does not decide it.
		const own = { head: { repo: { full_name: "owner/repo" } } };
		const forkHead = { head: { repo: { full_name: "contributor/repo" } } };
		const draftOnly = { draft: "true", pullRequest: { ...own, draft: true } };
		const fullIntegration = String(
			orchestrator.getIn(["jobs", "detect-changes", "outputs", "full-integration"]),
		);
		// The rest of the queue tier stays with `ci:full` on a pull request.
		for (const [event, run, shards, queue] of [
			["pull_request", { full: "false", light: "false", pullRequest: own }, "false", "false"],
			["pull_request", { full: "true", light: "false", pullRequest: own }, "true", "true"],
			["pull_request", { pullRequest: own }, "true", "true"],
			["pull_request", { full: "true", light: "true", pullRequest: own }, "false", "false"],
			["pull_request", { full: "false", light: "false", ...draftOnly }, "false", "false"],
			["pull_request", { full: "true", light: "false", ...draftOnly }, "true", "true"],
			["pull_request", { pullRequest: { ...own, draft: true } }, "true", "true"],
			[
				"pull_request",
				{ full: "false", light: "false", ...draftOnly, releaseCandidate: "true" },
				"true",
				"false",
			],
			[
				"pull_request",
				{ full: "false", light: "false", draft: "false", pullRequest: forkHead },
				"true",
				"false",
			],
			[
				"pull_request",
				{
					full: "false",
					light: "false",
					draft: "false",
					pullRequest: { ...forkHead, draft: true },
				},
				"true",
				"false",
			],
			[
				"pull_request",
				{ full: "false", light: "false", draft: "true", pullRequest: { ...forkHead, draft: true } },
				"false",
				"false",
			],
			[
				"pull_request",
				{ full: "false", light: "true", draft: "false", pullRequest: forkHead },
				"false",
				"false",
			],
			["merge_group", {}, "true", "true"],
			["push", {}, "true", "true"],
			["workflow_dispatch", {}, "true", "true"],
		] as const) {
			assert.equal(
				evaluateTierOutput(fullIntegration, event, run),
				shards,
				`full integration, ${event} ${JSON.stringify(run)}`,
			);
			assert.equal(evaluateTierOutput(decision, event, run), queue, `queue tier, ${event}`);
		}
		// Changing CI, browser specs or migrations does not promote every suite on a PR.
		for (const filter of ["migrations", "test-config", "build-config", "e2e", "extension-e2e"]) {
			assert.equal(
				evaluateTierOutput(decision, "pull_request", {
					full: "false",
					filter: { [filter]: "true" },
				}),
				"false",
				filter,
			);
		}
		assert.equal(
			evaluateTierOutput(decision, "pull_request", { full: "false", releaseCandidate: "true" }),
			"false",
			"release evidence does not opt a Version PR into every queue-tier suite",
		);
		assert.equal(orchestratorSource.includes("queue-tier-inputs"), false);

		// The queue tier is exactly these jobs, and the latency report counts them by these names.
		const guarded: string[] = [];
		for (const [file, caller] of [
			[".github/workflows/ci-build.yml", "Build"],
			[".github/workflows/ci-browser-tests.yml", "Browser tests"],
			[".github/workflows/ci-tests.yml", "Server tests"],
		] as const) {
			const callee = parseDocument(await readFile(file, "utf8"));
			const jobs = callee.get("jobs");
			assert.ok(isMap(jobs));
			for (const entry of jobs.items) {
				if (!isMap(entry.value)) {
					continue;
				}
				const condition = String(entry.value.get("if"));
				if (/inputs\.(?:queue_tier|full_integration) == 'true'/u.test(condition)) {
					const name = `${caller} / ${String(entry.value.get("name"))}`;
					guarded.push(String(entry.key));
					// A same-repository pull request leaves every guarded job to its merge group, so each counts
					// toward the revert criterion.
					assert.ok(
						QUEUE_TIER_JOBS.some((pattern) => pattern.test(name)),
						`report-ci-latency.ts counts ${name} as queue tier`,
					);
				}
			}
		}
		// The latency report reads a pull request's tier from this step of its run, not from its labels,
		// so the step runs exactly when the `queue-tier` output selects the queue tier.
		const recorded = `\${{ ${String(namedStep(orchestrator, ["jobs", "detect-changes"], QUEUE_TIER_STEP).get("if"))} }}`;
		for (const run of [
			{ full: "true", light: "false" },
			{ full: "false", light: "false" },
			{ full: "true", light: "true" },
			{ full: "false", light: "true" },
			{},
		]) {
			assert.equal(
				evaluateTierOutput(recorded, "pull_request", run),
				evaluateTierOutput(decision, "pull_request", run),
				`the record follows the queue tier: ${JSON.stringify(run)}`,
			);
		}
		assert.equal(evaluateTierOutput(recorded, "merge_group", {}), "false");
		assert.deepEqual(guarded.toSorted(), [
			"extension-e2e",
			"postgres-drill",
			...databaseWorkers,
			...Array.from({ length: committedShards() }, (_, index) => `server-integration-${index + 1}`),
			"webapp-e2e",
		]);
		// A pull request packages for the browser suites only when it runs them.
		assert.match(
			String(orchestrator.getIn(["jobs", "server-package", "if"])),
			/\(needs\.detect-changes\.outputs\.queue-tier == 'true' && \(needs\.detect-changes\.outputs\.e2e == 'true' \|\| needs\.detect-changes\.outputs\.extension-e2e == 'true'\)\)/u,
		);

		// A draft runs the fast tier only, unless it carries the label, and builds no image.
		const outputs = (name: string) =>
			String(orchestrator.getIn(["jobs", "detect-changes", "outputs", name]));
		const draft = { draft: true, head: { repo: { full_name: "owner/repo" } } };
		assert.equal(
			evaluateTierOutput(outputs("draft"), "pull_request", { full: "false", pullRequest: draft }),
			"true",
		);
		assert.equal(evaluateTierOutput(outputs("draft"), "pull_request", { full: "false" }), "false");
		assert.equal(
			evaluateTierOutput(outputs("draft"), "merge_group", { pullRequest: draft }),
			"false",
		);
		assert.equal(
			evaluateTierOutput(decision, "pull_request", {
				full: "false",
				filter: { "test-config": "true" },
				pullRequest: draft,
			}),
			"false",
			"a draft that changes the tier's inputs still runs only the fast tier",
		);
		assert.equal(
			evaluateTierOutput(decision, "pull_request", { full: "true", pullRequest: draft }),
			"true",
		);
		// The `ci:images` label is an explicit opt-in, and a release candidate always builds its evidence.
		const labelled = { full: "false", images: "true", pullRequest: draft };
		assert.equal(evaluateTierOutput(outputs("draft"), "pull_request", labelled), "false");
		assert.equal(evaluateTierOutput(outputs("head-images"), "pull_request", labelled), "true");
		assert.equal(
			evaluateTierOutput(outputs("head-images"), "pull_request", {
				full: "false",
				pullRequest: draft,
			}),
			"false",
		);
		// A pull request builds images only for the `ci:images` label, the Kubernetes jobs or release evidence;
		// the merge group builds every other changed image. An unreadable label builds them, except on
		// a draft. A fork builds none.
		const ready = { head: { repo: { full_name: "owner/repo" } } };
		const fork = { head: { repo: { full_name: "fork/repo" } } };
		for (const [event, run, images, head] of [
			["pull_request", { images: "false", pullRequest: ready }, "false", "false"],
			["pull_request", { images: "true", pullRequest: ready }, "true", "true"],
			["pull_request", { pullRequest: ready }, "true", "true"],
			["pull_request", { pullRequest: draft }, "false", "false"],
			[
				"pull_request",
				{ images: "false", pullRequest: ready, filter: { kubernetes: "true" } },
				"true",
				"true",
			],
			[
				"pull_request",
				{ images: "false", pullRequest: draft, filter: { kubernetes: "true" } },
				"false",
				"false",
			],
			[
				"pull_request",
				{ images: "false", pullRequest: ready, releaseCandidate: "true" },
				"true",
				"false",
			],
			[
				"pull_request",
				{ images: "false", pullRequest: draft, releaseCandidate: "true" },
				"true",
				"false",
			],
			[
				"pull_request",
				{ images: "true", pullRequest: fork, filter: { kubernetes: "true" } },
				"false",
				"false",
			],
			["merge_group", {}, "true", "false"],
			["push", {}, "true", "false"],
			["workflow_dispatch", {}, "true", "false"],
		] as const) {
			const label = `${event} ${JSON.stringify(run)}`;
			assert.equal(evaluateTierOutput(outputs("images"), event, run), images, `images: ${label}`);
			assert.equal(
				evaluateTierOutput(outputs("head-images"), event, run),
				head,
				`head-images: ${label}`,
			);
		}
		assert.equal(
			evaluateTierOutput(outputs("draft"), "pull_request", {
				full: "false",
				pullRequest: draft,
				releaseCandidate: "true",
			}),
			"false",
		);
		for (const name of ["vulnerability-database", "upstream-images", "Image-build"]) {
			assert.match(
				String(orchestrator.getIn(["jobs", name, "if"])),
				/needs\.detect-changes\.outputs\.draft != 'true'/u,
				`${name} skips drafts`,
			);
		}
		// Marking a draft ready starts the run it skipped. Enabling auto-merge starts no run:
		// ci-cd.mdx § Full integration status.
		const types = orchestrator.getIn(["on", "pull_request", "types"]);
		assert.ok(isSeq(types));
		assert.deepEqual(types.toJSON(), ["opened", "synchronize", "reopened", "ready_for_review"]);
		const optIn = namedStep(orchestrator, ["jobs", "detect-changes"], "Read the opt-in labels");
		assert.equal(optIn.get("continue-on-error"), true);
		assert.match(
			String(optIn.get("run")),
			/gh api "repos\/\$GITHUB_REPOSITORY\/pulls\/\$PR_NUMBER"/u,
		);
		const source = await readFile(".github/workflows/cicd.yml", "utf8");
		// The event payload keeps the labels of the push, so a re-run would not see the opt-in.
		assert.doesNotMatch(source, /github\.event\.pull_request\.labels/u);
		assert.doesNotMatch(
			JSON.stringify(orchestrator.getIn(["on", "pull_request"]) ?? {}),
			/labeled/u,
		);
		// The `Full integration` status reports on the numbered shards, so they take their own
		// selector. ci-cd.mdx § Full integration status.
		for (const [caller, input, output] of [
			["Build", "queue_tier", "queue-tier"],
			["Browser-tests", "queue_tier", "queue-tier"],
			["Test", "full_integration", "full-integration"],
		] as const) {
			assert.equal(
				orchestrator.getIn(["jobs", caller, "with", input]),
				`\${{ needs.detect-changes.outputs.${output} }}`,
				`${caller} receives the tier decision`,
			);
		}
		for (const [file, input, queue, fast] of [
			[
				".github/workflows/ci-build.yml",
				"queue_tier",
				[...databaseWorkers, "postgres-drill"],
				["server-api"],
			],
			[".github/workflows/ci-browser-tests.yml", "queue_tier", ["webapp-e2e", "extension-e2e"], []],
			[
				".github/workflows/ci-tests.yml",
				"full_integration",
				Array.from({ length: committedShards() }, (_, index) => `server-integration-${index + 1}`),
				["server-verification", "server-architecture", "server-integration"],
			],
		] as const) {
			const workflow = parseDocument(await readFile(file, "utf8"));
			assert.equal(workflow.getIn(["on", "workflow_call", "inputs", input, "required"]), true);
			// The database tests also run on every server pull request; the drills follow the migrations
			// and the files that the drills read.
			const conditions: Record<string, RegExp> = {
				...Object.fromEntries(
					databaseWorkers.map((name) => [
						name,
						/&& \(inputs\.queue_tier == 'true' \|\| inputs\.migrations_changed == 'true' \|\| inputs\.database_tier == 'true'\)$/u,
					]),
				),
				"postgres-drill":
					/&& \(inputs\.queue_tier == 'true' \|\| inputs\.migrations_changed == 'true' \|\| inputs\.drill_inputs_changed == 'true'\)$/u,
			};
			for (const name of queue) {
				assert.match(
					String(workflow.getIn(["jobs", name, "if"])),
					conditions[name] ?? new RegExp(`&& inputs\\.${input} == 'true'$`, "u"),
					`${name} belongs to the queue tier`,
				);
			}
			for (const name of fast) {
				assert.doesNotMatch(
					String(workflow.getIn(["jobs", name, "if"])),
					/queue_tier|full_integration/u,
					`${name} belongs to the fast tier`,
				);
			}
		}
	});

	void test("test reporters stop on cancellation and tolerate absent diagnostic files", async () => {
		const reporters = new Set<string>();
		for (const [file, source] of await workflowSources()) {
			visit(parseDocument(source), {
				Map(_key, declaration) {
					if (!String(declaration.get("uses")).startsWith("dorny/test-reporter@")) {
						return;
					}
					const inputs = stepInputs(declaration);
					const name = asString(inputs.get("name"), "report name");
					reporters.add(`${file}: ${name}`);
					for (const status of ["success", "failure", "cancelled"]) {
						assert.equal(
							expandExpressions(inputs.get("fail-on-empty"), { job: { status } }),
							String(status === "success"),
							`${file}: ${name}, ${status}: passing jobs still need reports`,
						);
					}
					assert.equal(inputs.get("fail-on-error"), false, `${file}: ${name}`);
					const expression = asString(declaration.get("if"), "report condition").replaceAll(
						/^\$\{\{\s*|\s*\}\}$/gu,
						"",
					);
					for (const cancelled of [false, true]) {
						const functions = [
							{ name: "always", minArgs: 0, maxArgs: 0, call: () => new data.BooleanData(true) },
							{
								name: "cancelled",
								minArgs: 0,
								maxArgs: 0,
								call: () => new data.BooleanData(cancelled),
							},
						];
						const parsed = new Parser(
							new Lexer(expression).lex().tokens,
							["env", "steps"],
							functions,
						).parse();
						const context: unknown = JSON.parse(
							JSON.stringify({
								env: { QUALITY_LEG: "webapp-report" },
								steps: {},
							}),
							data.reviver,
						);
						assert.ok(context instanceof data.Dictionary);
						assert.equal(
							new Evaluator(parsed, context, new Map(functions.map((entry) => [entry.name, entry])))
								.evaluate()
								.coerceString(),
							String(!cancelled),
							`${file}: ${name}, cancelled=${String(cancelled)}`,
						);
					}
				},
			});
		}
		assert.equal(reporters.size, 5);
	});

	void test("every database job resolves PostgreSQL behind its setup and waits before it runs", async () => {
		const resolver = "./.github/actions/postgres-image";
		let jobs = 0;
		for (const file of ["ci-tests.yml", "ci-build.yml", "ci-browser-tests.yml"]) {
			const workflow: unknown = parseDocument(
				await readFile(`.github/workflows/${file}`, "utf8"),
			).toJS();
			for (const [name, definition] of Object.entries(
				asRecord(valueAt(workflow, ["jobs"], file), file),
			)) {
				const where = `${file} ${name}`;
				const steps = asArray(asRecord(definition, where).steps ?? [], where).map((item) =>
					asRecord(item, where),
				);
				const phases = steps.flatMap((item, index) =>
					item.uses === resolver ? [{ phase: valueAt(item, ["with", "phase"], where), index }] : [],
				);
				if (phases.length > 0) {
					jobs += 1;
					assert.deepEqual(
						phases.map(({ phase }) => phase),
						["start", "wait"],
						`${where} starts the image once and waits for it once`,
					);
					const [start, wait] = phases.map(({ index }) => index);
					assert.match(
						String(steps.at((start ?? 0) - 1)?.uses),
						/^actions\/checkout@/u,
						`${where} starts the image right after checkout, so it overlaps the setup`,
					);
					const firstRun = steps.findIndex((item) => item.run !== undefined);
					assert.ok(
						wait !== undefined && wait < firstRun,
						`${where} waits for the image before its first command`,
					);
				}
			}
		}
		assert.ok(jobs >= 6, "the database jobs are still found");
	});

	void test("runs the integration tier once, under the status gate, off an untemplated command", async () => {
		const source = await readFile(".github/workflows/ci-tests.yml", "utf8");
		const workflow = parseDocument(source);
		const caller = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
		assert.equal(caller.hasIn(["jobs", "Test", "strategy"]), false);
		assert.equal(workflow.hasIn(["jobs", "server-integration", "strategy"]), false);
		const jobPath = ["jobs", "server-integration"];
		const run = namedStep(workflow, jobPath, "Run integration tests");
		const environment = run.get("env");
		assert.ok(isMap(environment));
		assert.match(
			String(environment.get("HEPHAESTUS_INTEGRATION_SHARD")),
			/env\.INTEGRATION_SHARD/u,
			"The shard's selector reaches the task as an environment value",
		);
		assert.equal(environment.get("HEPHAESTUS_SPLIT_INTEGRATION"), "true");
		assert.equal(
			namedStep(workflow, jobPath, "Upload test results").getIn(["with", "path"]),
			"server/application/build/test-results/integrationTest/**/TEST-*.xml",
		);
		const summary = namedStep(workflow, jobPath, "List the shard's classes");
		assert.equal(summary.get("continue-on-error"), undefined);
		assert.equal(
			summary.get("run"),
			'node scripts/integration-test-durations.ts summary "$SHARD" server/application/build/test-results/integrationTest',
		);
		const steps = workflow.getIn([...jobPath, "steps"]);
		assert.ok(isSeq(steps));
		const postgres = steps.items.find(
			(item) => isMap(item) && item.get("uses") === "./.github/actions/postgres-image",
		);
		assert.ok(isMap(postgres), "Integration shards resolve the published PostgreSQL image");
		assert.equal(
			environment.get("HEPHAESTUS_TEST_POSTGRES_IMAGE"),
			stepInputs(postgres).get("tag"),
			"Testcontainers starts the image that the job resolved",
		);
		// A broken hand-off would rebuild the Dockerfile in every shard and still pass.
		const property = "hephaestus.test.postgres-image";
		const gradle = await readFile("server/application/build.gradle.kts", "utf8");
		// At startup, each server deletes attempt folders that its database does not know.
		const profile = parseDocument(
			await readFile("server/application/src/test/resources/application-test.yml", "utf8"),
		);
		assert.equal(
			profile.getIn(["hephaestus", "fabric", "root"]),
			`\${java.io.tmpdir}/hephaestus-test-git-repos`,
			"Attempt folders must stay in the test JVM's temporary directory",
		);
		assert.match(
			gradle,
			/val scratch = temporaryDir\s+systemProperty\("java\.io\.tmpdir", scratch\.absolutePath\)/u,
			"Each integration part must use its Gradle task's temporary directory",
		);
		assert.match(gradle, /providers\.environmentVariable\("HEPHAESTUS_TEST_POSTGRES_IMAGE"\)/u);
		assert.ok(gradle.includes(`systemProperty("${property}", testPostgresImage.get())`));
		const container = await readFile(
			"server/application/src/test/java/de/tum/cit/aet/hephaestus/testconfig/PostgreSQLTestContainer.java",
			"utf8",
		);
		assert.ok(container.includes(`System.getProperty("${property}"`));
		assert.doesNotMatch(
			runScript(workflow, jobPath, "Run integration tests"),
			/\$\{\{/u,
			"The selector reaches Gradle through the environment, never through a run: script",
		);
		assert.equal((source.match(/run: vp run test:server:integration/gu) ?? []).length, 1);
		assert.equal(
			namedStep(workflow, jobPath, "Upload test results").getIn(["with", "name"]),
			`Test Results - Integration (\${{ (env.INTEGRATION_SHARD == 'review' || env.INTEGRATION_SHARD == 'affected') && env.INTEGRATION_SHARD || format('{0} of {1}', env.INTEGRATION_SHARD, env.INTEGRATION_COUNT) }})`,
		);
		const tasks = await readFile("vite.config.ts", "utf8");
		assert.match(
			await readFile("server/application/build.gradle.kts", "utf8"),
			/HEPHAESTUS_INTEGRATION_SHARD/u,
		);
		assert.match(
			tasks,
			/"test:server:integration": run\("node scripts\/test-server-integration\.ts"\)/u,
		);
		assert.match(
			await readFile("scripts/test-server-integration.ts", "utf8"),
			/":application:integrationTest"/u,
		);
		const orchestrator = await readFile(".github/workflows/cicd.yml", "utf8");
		assert.match(job(orchestrator, "Test"), /uses: \.\/\.github\/workflows\/ci-tests.yml/u);
		assert.ok(needsOf(parseDocument(orchestrator), "all-ci-passed").includes("Test"));
	});

	void test("image consumers do not wait for unrelated artifact checks, but the final verdict does", async () => {
		const workflow = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
		const build = workflow.getIn(["jobs", "Build", "needs"]);
		assert.ok(isSeq(build));
		assert.deepEqual(build.toJSON(), ["detect-changes", "server-package", "server-test-classes"]);
		// The image chain is the longest of a merge group, so no part of it waits for the test classes.
		for (const name of ["Image-build", "Browser-tests"]) {
			assert.ok(!needsClosure(workflow, name).has("server-test-classes"), name);
		}
		assert.deepEqual(needsOf(workflow, "Image-build"), [
			"detect-changes",
			"server-package",
			"Security",
		]);
		assert.deepEqual(needsOf(workflow, "Docker"), [
			"detect-changes",
			"vulnerability-database",
			"server-package",
			"Security",
			"Image-build",
		]);
		// A job that starts an image takes the build's digest, so it runs beside the scan and the signature.
		for (const name of [
			"Kubernetes",
			"Chart-upgrade",
			"Database-upgrade",
			"Server-image",
			"Sandbox-qualification",
		]) {
			assert.deepEqual(
				needsOf(workflow, name),
				name === "Database-upgrade"
					? ["detect-changes", "Security", "Image-build"]
					: ["detect-changes", "Image-build"],
				name,
			);
			assert.ok(!needsClosure(workflow, name).has("Docker"), name);
		}
		// Each of them gets the digests, down to the step that resolves the images. Without them the step waits for
		// a tag that follows the scan.
		const digests = `\${{ needs.Image-build.outputs.amd64-digests }}`;
		for (const [name, file] of [
			["Kubernetes", "ci-kubernetes.yml"],
			["Chart-upgrade", "chart-upgrade.yml"],
			["Database-upgrade", "release-upgrade.yml"],
		] as const) {
			assert.equal(workflow.getIn(["jobs", name, "with", "built-images"]), digests, name);
			const resolvers = resolversOf(
				parseDocument(await readFile(`.github/workflows/${file}`, "utf8")),
			);
			assert.ok(resolvers.length > 0, file);
			for (const [key, value] of resolvers) {
				assert.equal(value, `\${{ inputs.built-images }}`, `${file}: ${key}`);
			}
		}
		assert.deepEqual(
			resolversOf(workflow).filter(([key]) => key !== "Release-preflight"),
			[["Sandbox-qualification", digests]],
		);
		for (const name of ["Release-preflight"]) {
			const dependencies = workflow.getIn(["jobs", name, "needs"]);
			assert.ok(isSeq(dependencies));
			assert.deepEqual(dependencies.toJSON(), [
				"detect-changes",
				"Docker",
				...(name === "Release-preflight" ? ["vulnerability-database"] : []),
			]);
		}
		const gate = workflow.getIn(["jobs", "all-ci-passed", "needs"]);
		assert.ok(isSeq(gate));
		for (const name of [
			"server-package",
			"server-test-classes",
			"Build",
			"Test",
			"Image-build",
			"Docker",
			"Kubernetes",
			"Release-preflight",
		]) {
			assert.ok(
				gate.items.some((item) => isScalar(item) && item.value === name),
				`The final verdict must require ${name}`,
			);
		}
	});

	void test("only a run of the numbered shards passes or fails `Full integration`", async () => {
		const workflow = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
		const jobPath = ["jobs", "report-full-integration"];
		// Rulesets match a required context against check runs too, and both come from the Actions app.
		for (const file of await readdir(".github/workflows")) {
			const jobs = parseDocument(await readFile(`.github/workflows/${file}`, "utf8")).get("jobs");
			for (const entry of isMap(jobs) ? jobs.items : []) {
				assert.ok(
					!isMap(entry.value) || entry.value.get("name") !== "Full integration",
					`${file} names a job like the required status`,
				);
			}
		}
		const condition = asString(workflow.getIn([...jobPath, "if"]), "reporter condition");
		const parsed = new Parser(
			new Lexer(condition).lex().tokens,
			["github", "needs"],
			[{ name: "always", minArgs: 0, maxArgs: 0 }],
		).parse();
		const always = new Map([
			[
				"always",
				{ name: "always", minArgs: 0, maxArgs: 0, call: () => new data.BooleanData(true) },
			],
		]);
		const reports = (
			event: string,
			pullRequest: Record<string, unknown> = {},
			changes = "success",
			outputs?: Record<string, string>,
			tests = "success",
		) => {
			const context: unknown = JSON.parse(
				JSON.stringify({
					github: {
						event_name: event,
						repository: "owner/repo",
						event: { repository: { default_branch: "main" }, pull_request: pullRequest },
					},
					needs: {
						"detect-changes": {
							result: changes,
							outputs: outputs ?? { "server-changed": "true", "full-integration": "false" },
						},
						Test: { result: tests },
					},
				}),
				data.reviver,
			);
			assert.ok(context instanceof data.Dictionary);
			return new Evaluator(parsed, context, always).evaluate().coerceString() === "true";
		};
		const ownPullRequest = { base: { ref: "main" }, head: { repo: { full_name: "owner/repo" } } };
		assert.ok(reports("merge_group"));
		assert.ok(reports("pull_request", ownPullRequest));
		// A stacked layer enters the queue with its stack.
		assert.ok(reports("pull_request", { ...ownPullRequest, base: { ref: "layer" } }));
		// A fork's job runs only when it has a verdict, because its conclusion is that verdict.
		const fork = { ...ownPullRequest, head: { repo: { full_name: "fork/repo" } } };
		const base = { "pull-request-base": "main" };
		const shardRun = { ...base, "server-changed": "true", "full-integration": "true" };
		const noServerChange = { ...base, "server-changed": "false" };
		assert.ok(!reports("pull_request", fork, "success", { ...base, "server-changed": "true" }));
		assert.ok(reports("pull_request", fork, "success", noServerChange));
		assert.ok(reports("pull_request", fork, "success", shardRun, "success"));
		assert.ok(reports("pull_request", fork, "success", shardRun, "failure"));
		for (const tests of ["cancelled", "skipped"]) {
			assert.ok(!reports("pull_request", fork, "success", shardRun, tests), tests);
		}
		// One fork branch can head a pull request into each base: only the run into the default
		// branch, as the run read it, has a verdict. An unreadable base has none.
		for (const other of ["feature", ""]) {
			const into = { "pull-request-base": other };
			assert.ok(!reports("pull_request", fork, "success", { ...noServerChange, ...into }), other);
			assert.ok(
				!reports("pull_request", fork, "success", { ...shardRun, ...into }, "success"),
				other,
			);
		}
		assert.ok(!reports("pull_request", ownPullRequest, "failure"));
		assert.ok(!reports("push"));

		const publisher = namedStep(workflow, jobPath, "Create commit status");
		for (const [name, value] of [
			["SERVER_CHANGED", "needs.detect-changes.outputs.server-changed"],
			["FULL_INTEGRATION", "needs.detect-changes.outputs.full-integration"],
			["TESTS", "needs.Test.result"],
		] as const) {
			assert.equal(publisher.getIn(["env", name]), `\${{ ${value} }}`);
		}
		const script = String(stepInputs(publisher).get("script"));
		const head = "b".repeat(40);
		const outcome = { notice: 0, failed: 0 };
		const published = async (
			eventName: string,
			environment: Record<string, string>,
			repository: string | null = "owner/repo",
		) => {
			const calls: Record<string, unknown>[] = [];
			outcome.notice = 0;
			outcome.failed = 0;
			const sandbox = {
				context: {
					eventName,
					payload:
						eventName === "pull_request"
							? {
									pull_request: {
										head: {
											sha: head,
											repo: repository === null ? null : { full_name: repository },
										},
									},
								}
							: {},
					sha: "a".repeat(40),
					repo: { owner: "owner", repo: "repo" },
					serverUrl: "https://github.com",
					runId: 1,
				},
				github: {
					rest: {
						repos: {
							createCommitStatus: async (payload: unknown) => {
								calls.push(asRecord(payload, "commit status"));
							},
						},
					},
				},
				core: {
					info: () => undefined,
					notice: () => {
						outcome.notice += 1;
					},
					setFailed: () => {
						outcome.failed += 1;
					},
				},
				process: { env: environment },
				done: Promise.resolve(),
			};
			runInNewContext(`done = (async () => {\n${script}\n})();`, sandbox);
			await sandbox.done;
			assert.ok(calls.length <= 1);
			const [call] = calls;
			if (call === undefined) {
				return null;
			}
			assert.equal(call.context, "Full integration");
			assert.equal(call.sha, eventName === "pull_request" ? head : "a".repeat(40));
			return call.state;
		};
		const shards = { SERVER_CHANGED: "true", FULL_INTEGRATION: "true" };
		const fastTier = { SERVER_CHANGED: "true", FULL_INTEGRATION: "false", TESTS: "success" };
		assert.equal(await published("merge_group", {}), "success");
		assert.equal(await published("pull_request", { SERVER_CHANGED: "false" }), "success");
		assert.equal(await published("pull_request", { ...shards, TESTS: "success" }), "success");
		assert.equal(await published("pull_request", { ...shards, TESTS: "failure" }), "failure");
		for (const result of ["cancelled", "skipped", ""]) {
			assert.equal(await published("pull_request", { ...shards, TESTS: result }), null, result);
		}
		// A fast-tier run ran no shard, so it has no verdict, and it posts nothing.
		assert.equal(await published("pull_request", fastTier), null);
		// A fork's token cannot write statuses: its job ends in the verdict instead of publishing it.
		for (const [environment, notices, failures] of [
			[{ ...shards, TESTS: "success" }, 1, 0],
			[{ SERVER_CHANGED: "false" }, 1, 0],
			[{ ...shards, TESTS: "failure" }, 0, 1],
			[fastTier, 0, 0],
		] as const) {
			assert.equal(await published("pull_request", environment, "fork/repo"), null);
			assert.deepEqual(outcome, { notice: notices, failed: failures }, JSON.stringify(environment));
		}
		// A deleted fork leaves no head repository; the run is still a fork's and publishes nothing.
		assert.equal(await published("pull_request", { SERVER_CHANGED: "false" }, null), null);
		assert.deepEqual(outcome, { notice: 1, failed: 0 });
	});

	void test("a fork's verdict reaches its head commit without running fork code", async () => {
		const source = await readFile(".github/workflows/full-integration-fork.yml", "utf8");
		const workflow = parseDocument(source);
		assert.equal(hasWorkflowTrigger(workflow, "pull_request_target"), false);
		const plain = asRecord(workflow.toJS(), "full-integration-fork.yml");
		assert.deepEqual(asRecord(plain.on, "on").workflow_run, {
			workflows: ["CI/CD"],
			types: ["completed"],
		});
		assert.deepEqual(plain.permissions, {});
		const jobs = asRecord(plain.jobs, "jobs");
		assert.deepEqual(Object.keys(jobs), ["report"]);
		assert.deepEqual(asRecord(jobs.report, "report").permissions, {
			actions: "read",
			"pull-requests": "read",
			statuses: "write",
		});
		const jobPath = ["jobs", "report"];
		assert.match(
			String(workflow.getIn([...jobPath, "if"])),
			/github\.event\.workflow_run\.event == 'pull_request' &&\s+github\.event\.workflow_run\.path == '\.github\/workflows\/cicd\.yml' &&\s+github\.event\.workflow_run\.head_repository\.full_name != github\.repository/u,
		);
		// No checkout, no shell: the job reads one job's conclusion through the API and nothing else.
		const steps = workflow.getIn([...jobPath, "steps"]);
		assert.ok(isSeq(steps) && steps.items.length === 1);
		const publisher = namedStep(workflow, jobPath, "Create commit status");
		assert.match(String(publisher.get("uses")), /^actions\/github-script@[0-9a-f]{40}$/u);
		assert.equal(publisher.get("run"), undefined);
		assert.doesNotMatch(source, /actions\/checkout|actions\/download-artifact/u);
		for (const [name, value] of [
			["RUN_ID", "github.event.workflow_run.id"],
			["RUN_ATTEMPT", "github.event.workflow_run.run_attempt"],
			["HEAD_SHA", "github.event.workflow_run.head_sha"],
			["HEAD_REPOSITORY", "github.event.workflow_run.head_repository.full_name"],
			["HEAD_BRANCH", "github.event.workflow_run.head_branch"],
			["DEFAULT_BRANCH", "github.event.repository.default_branch"],
			["RUN_URL", "github.event.workflow_run.html_url"],
		] as const) {
			assert.equal(publisher.getIn(["env", name]), `\${{ ${value} }}`);
		}
		const script = String(stepInputs(publisher).get("script"));
		assert.doesNotMatch(
			script,
			/\$\{\{/u,
			"event data reaches the script only through its environment",
		);
		// It reads the job that the fork's own run ends in its verdict, by the name cicd.yml gives it.
		const orchestrator = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
		const name = String(orchestrator.getIn(["jobs", "report-full-integration", "name"]));
		assert.ok(script.includes(`job.name === '${name}'`));
		const head = "c".repeat(40);
		const fork = "fork/repo";
		const intoMain = { head: { sha: head, repo: { full_name: fork } }, base: { ref: "main" } };
		const published = async (
			conclusion: string | undefined,
			pulls: unknown[] = [intoMain],
			latestAttempt = 2,
		) => {
			const calls: Record<string, unknown>[] = [];
			const listed: unknown[] = [];
			const searched: unknown[] = [];
			const sandbox = {
				context: { repo: { owner: "owner", repo: "repo" } },
				github: {
					paginate: async (_method: unknown, parameters: unknown) => {
						listed.push(parameters);
						return [
							{
								name: `Server tests / Integration (1 of ${committedShards()})`,
								conclusion: "success",
							},
							...(conclusion === undefined ? [] : [{ name, conclusion }]),
						];
					},
					rest: {
						actions: {
							listJobsForWorkflowRunAttempt: {},
							getWorkflowRun: async () => ({ data: { run_attempt: latestAttempt } }),
						},
						pulls: {
							list: async (parameters: unknown) => {
								searched.push(parameters);
								return { data: pulls };
							},
						},
						repos: {
							createCommitStatus: async (payload: unknown) => {
								calls.push(asRecord(payload, "commit status"));
							},
						},
					},
				},
				core: { info: () => undefined },
				process: {
					env: {
						RUN_ID: "7",
						RUN_ATTEMPT: "2",
						HEAD_SHA: head,
						HEAD_REPOSITORY: fork,
						HEAD_BRANCH: "topic",
						DEFAULT_BRANCH: "main",
						RUN_URL: "https://run",
					},
				},
				done: Promise.resolve(),
			};
			runInNewContext(`done = (async () => {\n${script}\n})();`, sandbox);
			await sandbox.done;
			// The sandbox builds its objects in another realm, so compare them as data.
			assert.deepEqual(structuredClone(searched), [
				{ owner: "owner", repo: "repo", state: "open", head: "fork:topic", per_page: 100 },
			]);
			assert.ok(listed.length <= 1);
			if (listed.length === 1) {
				assert.deepEqual(structuredClone(listed), [
					{ owner: "owner", repo: "repo", run_id: 7, attempt_number: 2, per_page: 100 },
				]);
			}
			assert.ok(calls.length <= 1);
			const [call] = calls;
			if (call === undefined) {
				return null;
			}
			assert.equal(call.sha, head);
			assert.equal(call.context, "Full integration");
			return call.state;
		};
		assert.equal(await published("success"), "success");
		assert.equal(await published("failure"), "failure");
		for (const conclusion of ["skipped", "cancelled", undefined]) {
			assert.equal(await published(conclusion), null, String(conclusion));
		}
		// A shared commit heads another pull request too: only a fork pull request into the default
		// branch whose head is this commit takes the verdict.
		for (const pull of [
			{ ...intoMain, base: { ref: "feature" } },
			{ ...intoMain, head: { ...intoMain.head, sha: "d".repeat(40) } },
			{ ...intoMain, head: { ...intoMain.head, repo: { full_name: "other/repo" } } },
			{ ...intoMain, head: { ...intoMain.head, repo: null } },
		]) {
			assert.equal(await published("success", [pull]), null, JSON.stringify(pull));
		}
		assert.equal(await published("success", []), null);
		// A later attempt of the run decides instead.
		assert.equal(await published("success", [intoMain], 3), null);
	});

	void test("reports a failed merge-group run on its pull request, and only a failure", async () => {
		const source = await readFile(".github/workflows/cicd.yml", "utf8");
		const reporter = job(source, "report-unsuccessful-merge-group");
		assert.match(reporter, /needs: \[all-ci-passed\]/u);
		// A merge queue cancels the runs it regroups, which says nothing about the pull request. A
		// fail-fast cancel makes `cancelled()` true for the whole run, so only the gate's verdict tells
		// the run that failed from the run that a regroup dissolved.
		const workflow = parseDocument(source);
		const condition = asString(
			workflow.getIn(["jobs", "report-unsuccessful-merge-group", "if"]),
			"reporter condition",
		);
		assert.equal(
			condition,
			`\${{ always() && github.event_name == 'merge_group' && needs.all-ci-passed.outputs.verdict == 'failure' }}`,
		);
		assert.doesNotMatch(condition, /cancelled\(\)/u);
		// A leg can still fail while a regroup cancels the run: the comment waits until the queue has
		// dropped the entry, which a regroup never does.
		const reporterJob = asRecord(
			asRecord(asRecord(workflow.toJSON(), "cicd.yml").jobs, "cicd.yml jobs")[
				"report-unsuccessful-merge-group"
			],
			"reporter",
		);
		const steps = asArray(reporterJob.steps, "reporter steps");
		const lookup = asRecord(asRecord(steps[0], "reporter lookup").with, "reporter lookup with");
		assert.match(String(lookup.script), /mergeQueueEntry \{ id \}/u);
		assert.match(String(lookup.script), /mergeQueueEntry === null/u);
		assert.equal(
			asRecord(steps[1], "reporter comment").if,
			"steps.pull-request.outputs.number != ''",
		);
		// A same-repository pull request leaves the shards and the database tests to the merge group, so the
		// comment must not send the author to the merged result or a flake for their failure.
		const comment = String(
			asRecord(asRecord(steps[1], "reporter comment").with, "comment with").message,
		);
		assert.doesNotMatch(comment, /runs\s+the integration and database suites too/u);
		assert.match(comment, /numbered integration shards,\s+or the database tests and drills/u);
		assert.match(comment, /`ci:full`/u);
		const gate = ["jobs", "all-ci-passed"];
		assert.equal(
			workflow.getIn([...gate, "outputs", "verdict"]),
			`\${{ steps.evaluate.outputs.status }}`,
		);
		assert.equal(namedStep(workflow, gate, "Evaluate CI results").get("id"), "evaluate");
		for (const event of ["merge_group", "pull_request", "push", "workflow_dispatch"]) {
			for (const verdict of ["failure", "cancelled", "success", ""]) {
				for (const cancelled of [false, true]) {
					const result = verdict === "success" ? "success" : "failure";
					assert.equal(
						jobRuns(
							workflow,
							"report-unsuccessful-merge-group",
							event,
							{ "all-ci-passed": { result, outputs: { verdict } } },
							cancelled,
						),
						event === "merge_group" && verdict === "failure",
						`${event}, verdict ${verdict || "unset"}, run cancelled: ${String(cancelled)}`,
					);
				}
			}
		}
		// After a fail-fast cancel the gate publishes no `All CI Passed` status. No ruleset requires
		// that status: the required verdict is the `CI Status Gate` check itself.
		const publisher = namedStep(workflow, gate, "Create commit status");
		assert.match(String(publisher.get("if")), /!cancelled\(\)/u);
		const script = String(stepInputs(publisher).get("script"));
		const head = "b".repeat(40);
		const gateRun = async (
			eventName: string,
			jobStatus: string,
			repository: string | null = "owner/repo",
		) => {
			const calls: Record<string, unknown>[] = [];
			const outcome = { notice: 0, failed: 0 };
			const sandbox = {
				context: {
					payload:
						eventName === "pull_request"
							? {
									pull_request: {
										head: {
											sha: head,
											repo: repository === null ? null : { full_name: repository },
										},
									},
								}
							: {},
					sha: "a".repeat(40),
					repo: { owner: "owner", repo: "repo" },
				},
				github: {
					rest: {
						repos: {
							createCommitStatus: async (payload: unknown) => {
								calls.push(asRecord(payload, "commit status"));
							},
						},
					},
				},
				core: {
					notice: () => {
						outcome.notice += 1;
					},
					setFailed: () => {
						outcome.failed += 1;
					},
				},
				process: { env: { JOB_STATUS: jobStatus } },
				done: Promise.resolve(),
			};
			runInNewContext(`done = (async () => {\n${script}\n})();`, sandbox);
			await sandbox.done;
			return { calls, outcome };
		};
		// The repository's own runs publish `All CI Passed` on the head commit.
		for (const [eventName, sha] of [
			["pull_request", head],
			["merge_group", "a".repeat(40)],
		] as const) {
			for (const [jobStatus, state] of [
				["success", "success"],
				["failure", "failure"],
				["cancelled", "error"],
			] as const) {
				const { calls, outcome } = await gateRun(eventName, jobStatus);
				assert.equal(calls.length, 1, `${eventName} ${jobStatus}`);
				assert.deepEqual(
					[calls[0]?.context, calls[0]?.sha, calls[0]?.state],
					["All CI Passed", sha, state],
				);
				assert.deepEqual(outcome, { notice: 0, failed: 0 });
			}
		}
		// A fork's token cannot write statuses, and a 403 there would fail the required gate on a
		// green run. The fork's job ends in the verdict instead. A deleted fork has no head repository.
		for (const repository of ["fork/repo", null]) {
			for (const [jobStatus, notices, failures] of [
				["success", 1, 0],
				["failure", 0, 1],
				["cancelled", 0, 1],
			] as const) {
				const { calls, outcome } = await gateRun("pull_request", jobStatus, repository);
				assert.equal(calls.length, 0, `${String(repository)} ${jobStatus}`);
				assert.deepEqual(outcome, { notice: notices, failed: failures });
			}
		}
		assert.match(reporter, /pull-requests: write/u);
		// A ref the job cannot read is a missing report, so it fails rather than commenting nowhere.
		assert.match(reporter, /core\.setFailed/u);
	});

	void test("a merge group selects its jobs by the paths its own diff touches", async () => {
		const source = await readFile(".github/workflows/cicd.yml", "utf8");
		const workflow = parseDocument(source);

		// `!= 'pull_request'` reads every other event as "run everything", so it opts each new event
		// into the whole workflow. The ban cannot cover `detect-changes`, which holds the two outputs
		// that do test the event, so the decision every filtered job reads is pinned on its own.
		assert.doesNotMatch(
			source.replace(job(source, "detect-changes"), ""),
			/github\.event_name != 'pull_request'/u,
		);
		assert.match(
			String(workflow.getIn(["jobs", "detect-changes", "outputs", "unfiltered"])),
			/^\$\{\{ github\.event_name == 'push' \|\| github\.event_name == 'workflow_dispatch' \|\| steps\.unnamed_paths\.outputs\.found == 'true' \}\}$/u,
		);
		const detectSteps = workflow.getIn(["jobs", "detect-changes", "steps"]);
		assert.ok(isSeq(detectSteps));
		const unnamed = detectSteps.items.find(
			(item) => isMap(item) && item.get("id") === "unnamed_paths",
		);
		assert.ok(isMap(unnamed));
		assert.deepEqual(unnamed.toJSON(), {
			name: "Find changed paths that no quality leg names",
			id: "unnamed_paths",
			if: "github.event_name == 'pull_request' || github.event_name == 'merge_group'",
			env: {
				BASE_SHA: `\${{ github.event.pull_request.base.sha || steps.group_base.outputs.sha }}`,
			},
			run: 'node scripts/find-unnamed-paths.ts --from "$BASE_SHA"',
		});

		// Asserted on the condition, not the whole job: a `with:` input the condition never reads
		// must not satisfy it.
		for (const name of ["workflow-lint", "Quality", "server-package", "Security", "Image-build"]) {
			assert.match(
				String(workflow.getIn(["jobs", name, "if"])),
				/needs\.detect-changes\.outputs\.unfiltered == 'true'/u,
				`${name} does not read the path-selection decision`,
			);
		}
		// Test and the package job share one decision, which states the unfiltered events itself.
		assert.match(
			String(workflow.getIn(["jobs", "Test", "if"])),
			/needs\.detect-changes\.outputs\.server-tests == 'true'/u,
		);
		assert.ok(
			String(workflow.getIn(["jobs", "detect-changes", "outputs", "server-tests"])).includes(
				"github.event_name == 'push' || github.event_name == 'workflow_dispatch' || steps.unnamed_paths.outputs.found == 'true'",
			),
			"server-tests runs the suites for every unfiltered event",
		);

		// The image set may name the merge group, whose Kubernetes legs install every image, and the push,
		// which does not build again what a new advisory snapshot judged before it merged.
		assert.deepEqual(
			[
				...String(workflow.getIn(["jobs", "detect-changes", "outputs", "all-images"])).matchAll(
					/github\.event_name (?<operator>[!=]=) '(?<event>\w+)'/gu,
				),
			].map(({ groups }) => `${String(groups?.operator)} ${String(groups?.event)}`),
			["== merge_group", "!= push"],
		);
		// The caller owns which commit a run is a diff from; `ci-build.yml` derives nothing from
		// the event.
		const browserSource = await readFile(".github/workflows/ci-browser-tests.yml", "utf8");
		const build =
			(await readFile(".github/workflows/ci-build.yml", "utf8")) +
			browserSource.split("jobs:\n")[1];
		assert.doesNotMatch(build, /github\.event\.pull_request\.base\.sha/u);
	});

	void test("a pull request based on an unmerged branch still reaches a Docker verdict", async () => {
		const orchestrator = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
		const detect = ["jobs", "detect-changes"];
		const resolve = namedStep(
			orchestrator,
			detect,
			"Resolve the commit unchanged images are aliased from",
		);
		assert.equal(resolve.get("run"), "node scripts/resolve-alias-base.ts");
		// Only a pull request aliases, and only from a commit whose push run has published its images.
		assert.equal(
			resolve.getIn(["env", "ALIAS_IMAGES"]),
			`\${{ github.event_name == 'pull_request' }}`,
		);
		assert.match(
			String(orchestrator.getIn([...detect, "outputs", "alias-base"])),
			/^\$\{\{ steps\.alias_base\.outputs\.commit \}\}$/u,
		);

		// A layer's base is the head of an open pull request, which published no image of its own. The
		// walk ends on the commit the default branch contains, and that is what the tagging job aliases.
		const published = "a".repeat(40);
		assert.equal(
			await resolveAliasBase(
				"b".repeat(40),
				"main",
				{
					compare: async (base) => (base === published ? "ahead" : "diverged"),
					baseOf: async () => published,
				},
				[],
			),
			published,
		);

		const docker = parseDocument(await readFile(".github/workflows/ci-images.yml", "utf8"));
		const tagging = ["jobs", "tag-unchanged-images"];
		assert.match(
			String(orchestrator.getIn(["jobs", "Image-build", "with", "alias_base"])),
			/^\$\{\{ needs\.detect-changes\.outputs\.alias-base \}\}$/u,
		);
		const shell = runScript(docker, tagging, "Verify and tag unchanged images");
		assert.match(shell, /\$ALIAS_BASE/u);
		// The resolver accepts a base only when its inventory names every image of the checkout's
		// (scripts/resolve-alias-base.ts). That guards this job only while the job tags exactly those names.
		const { images } = parseInventory(
			JSON.parse(await readFile("security/release-images.json", "utf8")),
		);
		assert.deepEqual(
			[...shell.matchAll(/\btag_image (?<name>[a-z-]+)$/gmu)]
				.map(({ groups }) => groups?.name ?? "")
				.toSorted((a, b) => a.localeCompare(b)),
			images.toSorted((a, b) => a.localeCompare(b)),
		);
		assert.doesNotMatch(shell, /BASE_SHA/u);

		// A run that reaches no published commit builds every image rather than failing to alias one,
		// which leaves this job nothing to do and the Docker verdict green either way.
		assert.match(
			String(orchestrator.getIn([...detect, "outputs", "all-images"])),
			/steps\.alias_base\.outputs\.commit == ''/u,
		);
		for (const image of [
			"application_server_changed",
			"agent_images_changed",
			"postgres_image_changed",
		]) {
			assert.match(
				String(orchestrator.getIn(["jobs", "Image-build", "with", image])),
				/all-images == 'true'/u,
				`${image} must be built when the run has nothing to alias`,
			);
			assert.match(
				String(docker.getIn([...tagging, "if"])),
				new RegExp(`inputs\\.${image} != 'true'`, "u"),
			);
		}
	});

	void test("the CI gate publishes its own job's status, not the evaluation's verdict", async () => {
		const workflow = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
		const publisher = namedStep(workflow, ["jobs", "all-ci-passed"], "Create commit status");
		const dependencies = workflow.getIn(["jobs", "all-ci-passed", "needs"]);
		assert.ok(isSeq(dependencies));
		const complete = Object.fromEntries(
			dependencies.items.map((item) => {
				assert.ok(isScalar(item) && typeof item.value === "string");
				const completion = { result: "success" };
				return [item.value, completion] as const;
			}),
		);
		const [failedDependency, cancelledDependency] = Object.keys(complete);
		assert.ok(isSet(failedDependency) && isSet(cancelledDependency));
		const condition = asString(publisher.get("if"), "commit status condition");
		const expression = /^\$\{\{(?<body>[\s\S]+)\}\}$/u.exec(condition)?.groups?.body;
		assert.ok(isSet(expression));
		const parsed = new Parser(
			new Lexer(expression).lex().tokens,
			["needs"],
			[{ name: "cancelled", minArgs: 0, maxArgs: 0 }],
		).parse();
		// GitHub fills `job.status`, so this pins the wiring and runs the script against each value.
		assert.equal(publisher.getIn(["env", "JOB_STATUS"]), `\${{ job.status }}`);
		const script = String(stepInputs(publisher).get("script"));
		const published = async (
			jobStatus: string | undefined,
			results = complete,
			cancelled = false,
		) => {
			const context: unknown = JSON.parse(JSON.stringify({ needs: results }), data.reviver);
			assert.ok(context instanceof data.Dictionary);
			const functions = new Map([
				[
					"cancelled",
					{
						name: "cancelled",
						minArgs: 0,
						maxArgs: 0,
						call: () => new data.BooleanData(cancelled),
					},
				],
			]);
			const calls: unknown[] = [];
			const sandbox = {
				context: { payload: {}, sha: "a".repeat(40), repo: { owner: "owner", repo: "repo" } },
				github: {
					rest: {
						repos: {
							createCommitStatus: async (payload: unknown) => {
								calls.push(payload);
							},
						},
					},
				},
				process: { env: jobStatus === undefined ? {} : { JOB_STATUS: jobStatus } },
				done: Promise.resolve(),
			};
			if (new Evaluator(parsed, context, functions).evaluate().coerceString() === "true") {
				runInNewContext(`done = (async () => {\n${script}\n})();`, sandbox);
				await sandbox.done;
			}
			if (calls.length === 0) {
				return null;
			}
			assert.equal(calls.length, 1);
			const payload = asRecord(calls[0], "commit status");
			assert.equal(payload.sha, "a".repeat(40));
			return payload.state;
		};
		assert.equal(await published("success"), "success");
		assert.equal(await published("failure"), "failure");
		assert.equal(await published("cancelled"), "error");
		for (const unknown of [undefined, "", "neutral"]) {
			assert.equal(
				await published(unknown),
				"failure",
				`job status ${String(unknown)} is no success`,
			);
		}
		assert.equal(
			await published("success", { ...complete, [cancelledDependency]: { result: "skipped" } }),
			"success",
		);
		assert.equal(
			await published("failure", { ...complete, [failedDependency]: { result: "failure" } }),
			"failure",
		);
		for (const name of Object.keys(complete)) {
			assert.equal(
				await published("failure", { ...complete, [name]: { result: "cancelled" } }),
				null,
			);
		}
		assert.equal(
			await published("failure", {
				...complete,
				[failedDependency]: { result: "failure" },
				[cancelledDependency]: { result: "cancelled" },
			}),
			null,
		);
		assert.equal(await published("failure", complete, true), null);
	});

	void test("merge groups require release evidence when their aggregate tree changes the version", async (context) => {
		const workflow = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
		const candidateStep = namedStep(
			workflow,
			["jobs", "detect-changes"],
			"Detect the release candidate",
		);
		assert.equal(
			candidateStep.getIn(["env", "MERGE_BASE_SHA"]),
			`\${{ steps.group_base.outputs.sha }}`,
		);
		const directory = await mkdtemp(path.join(tmpdir(), "release-candidate-"));
		context.after(async () => rm(directory, { recursive: true, force: true }));
		const env = environmentForGitFixture();
		const git = (...args: string[]) => {
			const result = spawnSync("git", args, { cwd: directory, env, encoding: "utf8" });
			assert.equal(result.status, 0, result.stderr);
			return result.stdout.trim();
		};
		await mkdir(path.join(directory, ".changeset"));
		await writeFile(path.join(directory, ".changeset/config.json"), '{"baseBranch":"main"}');
		await writeFile(path.join(directory, "package.json"), '{"version":"0.1.0"}');
		git("init", "-q");
		git("add", ".");
		git("-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "-qm", "base");
		const base = git("rev-parse", "HEAD");
		const output = path.join(directory, "output");
		const detect = async (sha: string) => {
			await writeFile(output, "");
			const result = spawnSync(
				"bash",
				["--noprofile", "--norc", "-e", "-c", String(candidateStep.get("run"))],
				{
					cwd: directory,
					encoding: "utf8",
					env: {
						...env,
						HEAD_BRANCH: "gh-readonly-queue/main/pr-1-example",
						MERGE_BASE_SHA: sha,
						GITHUB_OUTPUT: output,
					},
				},
			);
			return { status: result.status, output: await readFile(output, "utf8") };
		};
		assert.deepEqual(await detect(base), { status: 0, output: "release-candidate=false\n" });
		await writeFile(path.join(directory, "package.json"), '{"version":"0.2.0"}');
		assert.deepEqual(await detect(base), { status: 0, output: "release-candidate=true\n" });
		const unknownBase = await detect("0".repeat(40));
		assert.notEqual(unknownBase.status, 0);
		await writeFile(path.join(directory, "package.json"), "{}");
		const unversioned = await detect(base);
		assert.notEqual(unversioned.status, 0);
	});

	void test("fails the CI gate on the Version PR when its release evidence preflight did not", async () => {
		// Every run that can satisfy the gate must require the candidate's own release evidence.
		const workflow = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
		const detection = ["jobs", "detect-changes"];

		// One home for the branch name: the workflow reads it out of the same `.changeset/config.json`
		// `versionBranch()` reads, so this runs the workflow's own shell and requires the two to agree
		// rather than restating either. A base-branch rename moves both or fails here.
		const detect = runScript(workflow, detection, "Detect the release candidate");
		const branch = versionBranch(JSON.parse(await readFile(".changeset/config.json", "utf8")));
		const detected = async (head: string): Promise<string | undefined> => {
			const result = await runStep(detect, { HEAD_BRANCH: head, MERGE_BASE_SHA: "" });
			return result.outputs["release-candidate"];
		};
		assert.equal(await detected(branch), "true");
		for (const other of [
			"main",
			`${branch}-old`,
			"changeset-release/release-1.0",
			"renovate/vite",
		]) {
			assert.equal(await detected(other), "false", `${other} is not the Version PR's branch`);
		}

		// The gate can only demand a preflight it lets run. On that branch the preflight runs for
		// every event, and a rename-only skip must not take the image builds it needs away.
		assert.match(
			String(workflow.getIn(["jobs", "Release-preflight", "if"])),
			/needs\.detect-changes\.outputs\.release-preflight == 'true'/u,
		);
		assert.match(
			String(workflow.getIn([...detection, "outputs", "should_skip"])),
			/steps\.release_candidate\.outputs\.release-candidate != 'true'/u,
		);

		// The verdict itself, run rather than read. Its needs are the jobs it judges, so a new one is
		// covered here the moment it is added.
		const gate = ["jobs", "all-ci-passed"];
		const needed = workflow.getIn([...gate, "needs"]);
		assert.ok(isSeq(needed));
		const green = Object.fromEntries(
			needed.items.map((item) => {
				const name = isScalar(item) ? item.value : item;
				assert.ok(typeof name === "string");
				return [name, "success"];
			}),
		);
		const evaluate = runScript(workflow, gate, "Evaluate CI results");
		assert.equal(
			namedStep(workflow, gate, "Evaluate CI results").getIn(["env", "NEEDS"]),
			`\${{ toJSON(needs) }}`,
		);
		// Narrowed to what the verdict is: the step's own diagnosis is for a failure to carry, not
		// something an expected verdict should have to spell out. `needs` stands for what the runner
		// passes when it differs from what the rendered expressions read.
		const verdict = async (
			results: Record<string, string>,
			onVersionBranch: boolean,
			needs = JSON.stringify(jobsOf({ ...green, ...results })),
			summary?: string,
			seededUpgrade = false,
			queueServerImage = false,
			renameOnly = false,
			releaseChecks: Record<string, string> = {},
		) => {
			const run = await runStep(
				render(
					evaluate,
					{ ...green, ...results },
					{
						...Object.fromEntries(
							Object.values(OUTPUTS_BY_STAGE)
								.flat()
								.map((output) => [output, "false"]),
						),
						"release-candidate": String(onVersionBranch),
						"seeded-upgrade": String(seededUpgrade),
						"queue-server-image": String(queueServerImage),
						"rename-only": String(renameOnly),
						"release-preflight": String(onVersionBranch),
						"chart-upgrade": "false",
						"sandbox-qualification": "false",
						"advisory-snapshot": "false",
						images: "true",
						draft: "false",
						publishable: "true",
						should_skip: "false",
						"queue-run": "",
						...releaseChecks,
					},
					{ event: releaseChecks.MERGE_GROUP === "true" ? "merge_group" : "pull_request" },
				),
				{
					NEEDS: needs,
					MERGE_GROUP: releaseChecks.MERGE_GROUP ?? "false",
					...(summary === undefined ? {} : { GITHUB_STEP_SUMMARY: summary }),
				},
			);
			return { failed: run.failed, outputs: run.outputs };
		};
		const passes = { failed: false, outputs: { status: "success" } };
		const fails = { failed: true, outputs: { status: "failure" } };

		// A merge group that changes a migration needs its seeded upgrade to have run and passed.
		assert.deepEqual(
			await verdict({ "Database-upgrade": "skipped" }, false, undefined, undefined, true),
			fails,
		);
		assert.deepEqual(
			await verdict({ "Database-upgrade": "success" }, false, undefined, undefined, true),
			passes,
		);
		assert.deepEqual(await verdict({ "Database-upgrade": "skipped" }, false), passes);

		// A merge group that changes the server image needs its startup check to have run and passed.
		const imageCheck = async (result: string, queued: boolean) =>
			verdict({ "Server-image": result }, false, undefined, undefined, false, queued);
		assert.deepEqual(await imageCheck("skipped", true), fails);
		assert.deepEqual(await imageCheck("success", true), passes);
		assert.deepEqual(await imageCheck("skipped", false), passes);

		// A new advisory snapshot needs a verdict on every image, on its pull request and in its merge
		// group. A run that builds no image on purpose still passes.
		const snapshot = async (result: string, outputs: Record<string, string> = {}) =>
			verdict(
				{ Docker: result, "Image-build": result },
				false,
				undefined,
				undefined,
				false,
				false,
				false,
				{ "advisory-snapshot": "true", ...outputs },
			);
		for (const group of ["false", "true"]) {
			assert.deepEqual(await snapshot("skipped", { MERGE_GROUP: group }), fails, group);
			assert.deepEqual(await snapshot("success", { MERGE_GROUP: group }), passes, group);
		}
		for (const [output, value] of [
			["images", "false"],
			["draft", "true"],
			["should_skip", "true"],
		] as const) {
			assert.deepEqual(await snapshot("skipped", { [output]: value }), passes, output);
		}

		// A rename-only head skips the other legs, so the gate requires the three it still runs.
		const renamed = async (results: Record<string, string>) =>
			verdict(results, false, undefined, undefined, false, false, true);
		assert.deepEqual(await renamed({}), passes);
		for (const leg of ["Security", "server-package", "Build"]) {
			assert.deepEqual(await renamed({ [leg]: "skipped" }), fails, leg);
			assert.deepEqual(
				await verdict({ [leg]: "skipped" }, false),
				passes,
				`${leg} may skip on another head`,
			);
		}

		// A job abandoned before it concluded is neither a failure nor a cancellation, and it is not a
		// success or a skip either.
		const skipped = Object.fromEntries(Object.keys(green).map((name) => [name, "skipped"]));
		const abandoned = {
			...skipped,
			Changesets: "success",
			"detect-changes": "abandoned",
			"gradle-wrapper": "abandoned",
		};
		assert.deepEqual(await verdict(abandoned, false), fails);
		// Each bad result on its own, among jobs that all succeeded, so it is the one the gate refuses.
		assert.deepEqual(await verdict({ "detect-changes": "" }, false), fails);
		const withDetection = (entry: unknown) =>
			JSON.stringify({ ...jobsOf(green), "detect-changes": entry });
		for (const invalid of [
			{ outputs: {} },
			{ result: null },
			{ result: "neutral" },
			{ result: "abandoned" },
			null,
		]) {
			assert.deepEqual(
				await verdict({}, false, withDetection(invalid)),
				fails,
				`${JSON.stringify(invalid)} is no result`,
			);
		}
		for (const needs of ["", "not json", "{}", "[]", `"success"`]) {
			assert.deepEqual(await verdict({}, false, needs), fails, `needs ${needs} judge nothing`);
		}
		// The same jobs with results do pass, skipped ones included.
		assert.deepEqual(await verdict({ ...skipped, Changesets: "success" }, false), passes);
		// A merge group that cancelled itself after a failed leg reports that failure. A regroup that
		// cancelled the run reports a cancellation. The merge-group reporter reads this difference.
		const afterCancel = { Test: "cancelled", Docker: "cancelled" };
		assert.deepEqual(await verdict({ ...afterCancel, Security: "failure" }, false), fails);
		assert.deepEqual(await verdict(afterCancel, false), {
			failed: true,
			outputs: { status: "cancelled" },
		});
		assert.deepEqual(await verdict({}, false), passes);

		// A directory cannot be opened as a summary file. Reporting loss does not change validation.
		assert.deepEqual(await verdict({}, false, JSON.stringify(jobsOf(green)), tmpdir()), passes);
		assert.deepEqual(
			await verdict({ Quality: "failure" }, false, JSON.stringify(jobsOf(green)), tmpdir()),
			fails,
		);

		// An ordinary pull request legitimately skips the preflight, and blocking one would block
		// every pull request in the repository.
		assert.deepEqual(await verdict({ "Release-preflight": "skipped" }, false), passes);
		// Nothing else changes meaning on that branch: a dispatched run has no `Changesets` job, and
		// a path filter may skip any other leg, exactly as on `main`.
		assert.deepEqual(await verdict({ Changesets: "skipped" }, true), passes);
		// The Version PR, whichever run reports the gate: a preflight that did not succeed fails it.
		for (const preflight of ["skipped", "failure", "cancelled"]) {
			const result = await verdict({ "Release-preflight": preflight }, true);
			assert.equal(result.failed, true, `preflight ${preflight} must fail the gate`);
		}

		// A demand the run cannot satisfy is not a gate, it is a wall. The preflight evidences every
		// image on both published platforms — the vulnerability policy's match key includes the
		// platform, so an arm64-only finding must not reach a release undiscovered — and it can only
		// do that for manifests that exist. So wherever the gate demands a preflight, the same run's
		// image builds have to publish both.
		const architectures = String(workflow.getIn([...detection, "outputs", "platforms"]));
		const shape =
			/^\$\{\{ github\.event_name == '(?<event>\w+)' && steps\.release_candidate\.outputs\.release-candidate != 'true' && steps\.filter\.outputs\.advisory-snapshot != 'true' && '\["linux\/amd64"\]' \|\| '\["linux\/amd64","linux\/arm64"\]' \}\}$/u.exec(
				architectures,
			);
		assert.ok(shape, `this test cannot evaluate \`${architectures}\``);
		const bothPlatforms = (event: string, onVersionBranch: boolean): boolean =>
			event !== shape.groups?.event || onVersionBranch;
		const events = ["pull_request", "merge_group", "workflow_dispatch", "push"];
		for (const onVersionBranch of [true, false]) {
			const result = await verdict({ "Release-preflight": "skipped" }, onVersionBranch);
			const demanded = result.failed;
			for (const event of events) {
				assert.ok(
					!demanded || bothPlatforms(event, onVersionBranch),
					`a ${event} run that the gate demands a preflight from must publish both platforms`,
				);
			}
		}
		// A pull request push builds one architecture, so CI load stays per push what it was. The merge
		// group still builds both, so an arm64 failure is found once per merge, before main.
		assert.deepEqual(
			events.map((event) => bothPlatforms(event, false)),
			[false, true, true, true],
		);

		// Nor can the gate demand evidence for images the run never published. Off that branch a pull
		// request builds what its diff touched and aliases the rest from `main`, which is right for a
		// preview and cannot serve the preflight: an alias is an image another commit's run built —
		// often the merged pull request's `linux/amd64` candidate — and the evidence must describe
		// the artefacts this commit would release. So the version branch publishes every release
		// image itself, under every event, exactly as its dispatch run did.
		const complete = String(workflow.getIn([...detection, "outputs", "all-images"]));
		assert.match(
			complete,
			/^\$\{\{ steps\.alias_base\.outputs\.commit == '' \|\| steps\.release_candidate\.outputs\.release-candidate == 'true' \|\| \(github\.event_name == 'merge_group' && \(steps\.filter\.outputs\.kubernetes == 'true' \|\| steps\.filter\.outputs\.chart-upgrade == 'true' \|\| steps\.filter\.outputs\.sandbox-qualification == 'true' \|\| steps\.filter\.outputs\.release-evidence == 'true'\)\) \|\| \(github\.event_name != 'push' && steps\.filter\.outputs\.advisory-snapshot == 'true'\) \}\}$/u,
		);
		// A run builds every image when it resolved no commit to alias from, so which events can
		// resolve one is read from the resolver's own condition rather than restated here.
		const steps = workflow.getIn([...detection, "steps"]);
		assert.ok(isSeq(steps));
		const resolver = steps.items.find(
			(candidate) => isMap(candidate) && candidate.get("id") === "alias_base",
		);
		assert.ok(isMap(resolver));
		// The resolver calls the API, and a merge group's failed run drops its pull requests from the
		// queue without failing a check on them. An unresolved base is already the safe answer.
		assert.equal(resolver.get("continue-on-error"), true);
		const resolves = String(resolver.get("if"));
		const aliasing = [...resolves.matchAll(/github\.event_name == '(?<event>\w+)'/gu)].map(
			({ groups }) => String(groups?.event),
		);
		assert.equal(aliasing.length, 2, `this test cannot evaluate \`${resolves}\``);
		const buildsEveryImage = (
			event: string,
			onVersionBranch: boolean,
			nothingToAlias = false,
		): boolean => !aliasing.includes(event) || nothingToAlias || onVersionBranch;
		for (const event of events) {
			assert.ok(
				buildsEveryImage(event, true),
				`a ${event} run on the Version PR's branch must publish every release image itself`,
			);
		}
		assert.deepEqual(
			Object.fromEntries(events.map((event) => [event, buildsEveryImage(event, false)])),
			{ pull_request: false, merge_group: false, workflow_dispatch: true, push: true },
		);
		// The other run with nothing to alias: a pull request whose chain of bases reaches no
		// published commit builds the whole set rather than failing to alias one.
		assert.ok(buildsEveryImage("pull_request", false, true));

		// One home for that decision too: an input that selects an image reads it, and no input
		// re-tests the event on its own. The package and server image selectors read it directly.
		for (const at of [
			["jobs", "server-package", "if"],
			["jobs", "Image-build", "with", "server"],
		]) {
			const condition = String(workflow.getIn(at));
			assert.match(condition, /needs\.detect-changes\.outputs\.all-images == 'true'/u);
			assert.doesNotMatch(condition, /github\.event_name/u);
		}
		const imageInputs = {
			"Image-build": [
				"application_server_changed",
				"agent_images_changed",
				"postgres_image_changed",
			],
		};
		for (const [caller, inputs] of Object.entries(imageInputs)) {
			for (const name of inputs) {
				const value = String(workflow.getIn(["jobs", caller, "with", name]));
				assert.match(
					value,
					/needs\.detect-changes\.outputs\.all-images == 'true'/u,
					`${caller}.${name} must read the one decision`,
				);
				assert.doesNotMatch(
					value,
					/github\.event_name/u,
					`${caller}.${name} must not test the event itself`,
				);
			}
		}
		// And the alias cannot run behind their backs: it is reachable only while some image is
		// unchanged, so a run that builds the whole set evidences nothing another run published.
		const images = parseDocument(await readFile(".github/workflows/ci-images.yml", "utf8"));
		const publication = parseDocument(
			await readFile(".github/workflows/reusable-docker-build.yml", "utf8"),
		);
		const alias = String(images.getIn(["jobs", "tag-unchanged-images", "if"]));
		for (const name of imageInputs["Image-build"]) {
			assert.match(alias, new RegExp(`inputs\\.${name} != 'true'`, "u"));
		}
		for (const [called, builder] of [
			[images, "build"],
			[images, "build-arm64"],
			[publication, "scan"],
			[publication, "merge"],
		] as const) {
			assert.doesNotMatch(
				String(called.getIn(["jobs", builder, "if"])),
				/github\.event_name/u,
				`${builder} must not re-test the event its caller already decided on`,
			);
		}

		// Only a pull request aliases, so a merge group that runs the Kubernetes legs, which install
		// every image under the run's commit, must build them all.
		assert.match(alias, /github\.event_name == 'pull_request'/u);
		assert.match(
			String(workflow.getIn([...detection, "outputs", "kubernetes"])),
			/^\$\{\{ steps\.filter\.outputs\.kubernetes \}\}$/u,
		);
		assert.match(
			String(workflow.getIn(["jobs", "Kubernetes", "if"])),
			/needs\.detect-changes\.outputs\.kubernetes == 'true'/u,
		);
		// So does every other job that installs the run's images by its commit: the chart upgrade, the
		// sandbox qualification and the release evidence.
		const queued = /\(github\.event_name == 'merge_group' && \((?<filters>[^()]*)\)\)/u.exec(
			complete,
		);
		const listed = queued?.groups?.filters;
		assert.ok(listed !== undefined, `this test cannot evaluate \`${complete}\``);
		for (const filter of [
			"kubernetes",
			"chart-upgrade",
			"sandbox-qualification",
			"release-evidence",
		]) {
			assert.ok(
				listed.includes(`steps.filter.outputs.${filter} == 'true'`),
				`a merge group that selects ${filter} builds every image`,
			);
		}
	});
});

// Every other run on `main` is the only one its commit will ever get, and something downstream reads
// the record it leaves: a cancelled security scan is a commit Scorecard counts as unscanned, and a
// cancelled ratchet is a merge nobody checked. Two merges a minute apart are enough to lose one.
void test("a workflow triggered by main does not cancel the run main is judged by", async () => {
	const sources = await workflowSources();
	const offenders: string[] = [];
	for (const [file, source] of sources) {
		const branches = parseDocument(source).getIn(["on", "push", "branches"]);
		if (
			!isSeq(branches) ||
			!branches.items.some((item) => isScalar(item) && item.value === "main")
		) {
			continue;
		}
		if (
			parseDocument(source).getIn(["concurrency", "cancel-in-progress"]) === true &&
			!Object.hasOwn(REPLACEABLE_MAIN_RUNS, file)
		) {
			offenders.push(file);
		}
	}
	assert.deepEqual(offenders, [], "these cancel a run on main that nothing else will repeat");
	for (const [file, exception] of Object.entries(REPLACEABLE_MAIN_RUNS)) {
		assert.ok(exception.reason.trim(), `${file} must say why its run is replaceable`);
		assert.equal(
			parseDocument(sources.get(file) ?? "").getIn([
				...exception.concurrency,
				"cancel-in-progress",
			]),
			true,
			`${file} no longer cancels, so it no longer needs an exception`,
		);
	}
});

// A push to a pull request leaves its earlier run validating a commit nobody will merge, and every
// such run holds runners the next pull request queues for. Cancelling it must not reach another
// pull request's run, or a run on main or in the merge queue: those are the only runs their commits get.
// GitHub marks every job of a cancelled run cancelled, whatever its condition says, and the head shows
// those checks until the next run's jobs reach the same names.
void test("a pull-request workflow cancels its superseded runs and nothing else", async () => {
	const repository = "hephaestus-build/Hephaestus";
	// Every pull request pushes the same branch name: two forks can each push `patch-1`.
	const pullRequest = (event: string, number: number, sha: string, head = repository) => ({
		event_name: event,
		ref: event === "pull_request" ? `refs/pull/${number}/merge` : "refs/heads/main",
		ref_name: event === "pull_request" ? `${number}/merge` : "main",
		head_ref: "patch-1",
		sha,
		event: {
			action: "synchronize",
			number,
			// ci-visual-review.yml starts only for this label, and another label's run has a lane of its own.
			label: { name: "visual-review" },
			pull_request: { number, head: { sha, ref: "patch-1", repo: { full_name: head } } },
			repository: { default_branch: "main" },
		},
	});
	const queue = `refs/heads/gh-readonly-queue/main/pr-1-${"c".repeat(40)}`;
	const otherRuns = [
		["push", { ref: "refs/heads/main", ref_name: "main" }],
		["schedule", { ref: "refs/heads/main", ref_name: "main" }],
		["merge_group", { ref: queue, ref_name: queue.slice("refs/heads/".length) }],
	] as const;
	const offenders: string[] = [];
	for (const [file, source] of await workflowSources()) {
		const workflow = parseDocument(source);
		const event = ["pull_request", "pull_request_target"].find((name) =>
			workflow.hasIn(["on", name]),
		);
		if (event === undefined) {
			continue;
		}
		const lane = (concurrency: string[], github: Record<string, unknown>) => {
			const context = { github: { workflow: workflow.get("name"), repository, ...github } };
			return {
				group: expandExpressions(workflow.getIn([...concurrency, "group"]), context),
				cancels:
					expandExpressions(workflow.getIn([...concurrency, "cancel-in-progress"]), context) ===
					"true",
			};
		};
		if (Object.hasOwn(UNCANCELLED_PULL_REQUEST_RUNS, file)) {
			const jobs = workflow.get("jobs");
			assert.ok(isMap(jobs), file);
			for (const concurrency of [
				["concurrency"],
				...jobs.items.map((entry) => ["jobs", String(entry.key), "concurrency"]),
			]) {
				if (lane(concurrency, pullRequest(event, 1, "a".repeat(40))).cancels) {
					offenders.push(
						`${file}: exempt, but ${concurrency.join(".")} cancels a pull-request run`,
					);
				}
			}
			continue;
		}
		const scopes = validationConcurrencyScopes(
			workflow,
			(location) => lane(location, pullRequest(event, 1, "a".repeat(40))).cancels,
		);
		assert.notEqual(
			scopes.length,
			0,
			`${file}: no concurrency group cancels superseded validation`,
		);
		for (const concurrency of scopes) {
			const first = lane(concurrency, pullRequest(event, 1, "a".repeat(40)));
			const again = lane(concurrency, pullRequest(event, 1, "b".repeat(40)));
			if (!first.cancels || again.group !== first.group) {
				offenders.push(`${file}: a push to a pull request does not cancel its earlier run`);
			}
			if (lane(concurrency, pullRequest(event, 2, "a".repeat(40))).group === first.group) {
				offenders.push(`${file}: one pull request cancels another's run`);
			}
			const fork = lane(concurrency, pullRequest(event, 3, "a".repeat(40), "fork/Hephaestus"));
			if (fork.group === first.group) {
				offenders.push(`${file}: a fork's pull request cancels a run with the same branch name`);
			}
			for (const [trigger, github] of otherRuns) {
				if (!workflow.hasIn(["on", trigger])) {
					continue;
				}
				const run = lane(concurrency, {
					event_name: trigger,
					head_ref: "",
					sha: "d".repeat(40),
					event: { repository: { default_branch: "main" } },
					...github,
				});
				if (run.group === first.group) {
					offenders.push(`${file}: a pull request cancels a ${trigger} run`);
				}
				if (run.cancels && !(trigger === "push" && Object.hasOwn(REPLACEABLE_MAIN_RUNS, file))) {
					offenders.push(`${file}: a ${trigger} run cancels its predecessor`);
				}
			}
		}
	}
	assert.deepEqual(offenders, []);
	const sources = await workflowSources();
	for (const [file, reason] of Object.entries(UNCANCELLED_PULL_REQUEST_RUNS)) {
		assert.ok(reason.trim(), `${file} must say why it keeps superseded runs`);
		const workflow = parseDocument(sources.get(file) ?? "");
		assert.ok(
			workflow.hasIn(["on", "pull_request"]) || workflow.hasIn(["on", "pull_request_target"]),
			`${file} no longer runs on pull requests, so it no longer needs an exception`,
		);
	}
});

void test("pnpm reuses only trusted native verification verdicts and still runs a frozen install", async () => {
	const action = parseDocument(
		await readFile(".github/actions/setup-toolchain/action.yml", "utf8"),
	);
	const actionPath = ["runs"];
	const locate = namedStep(action, actionPath, "Locate pnpm verification cache");
	const restore = namedStep(action, actionPath, "Restore pnpm verification cache");
	const install = namedStep(action, actionPath, "Install dependencies");
	const proof = namedStep(action, actionPath, "Verify pnpm verification cache");
	const save = namedStep(action, actionPath, "Save pnpm verification cache");
	const steps = action.getIn(["runs", "steps"]);
	assert.ok(isSeq(steps));
	assert.ok(steps.items.indexOf(locate) < steps.items.indexOf(restore));
	assert.ok(steps.items.indexOf(restore) < steps.items.indexOf(install));
	assert.ok(steps.items.indexOf(install) < steps.items.indexOf(proof));
	assert.ok(steps.items.indexOf(proof) < steps.items.indexOf(save));
	for (const declaration of [locate, restore, install, proof]) {
		assert.equal(declaration.get("if"), "inputs.install == 'frozen'");
	}
	assert.equal(
		install.get("run"),
		"pnpm install --frozen-lockfile --ignore-scripts --no-trust-lockfile",
	);
	assert.match(String(locate.get("run")), /\$\(pnpm cache path\)/u);
	assert.match(
		String(locate.get("run")),
		/require\("node:path"\)\.join\(process\.argv\[1\], "lockfile-verified\.jsonl"\)/u,
	);
	assert.equal(
		proof.getIn(["env", "PNPM_VERIFICATION_CACHE"]),
		`\${{ steps.pnpm-verification-path.outputs.path }}`,
	);
	assert.match(String(proof.get("run")), /statSync\(process\.argv\[1\]\)\.isFile\(\)/u);
	assert.match(String(restore.get("uses")), /^actions\/cache\/restore@/u);
	assert.match(String(save.get("uses")), /^actions\/cache\/save@/u);
	const restored = stepInputs(restore);
	assert.deepEqual(stepInputs(save).toJSON(), restored.toJSON());
	assert.equal(restored.get("path"), `\${{ steps.pnpm-verification-path.outputs.path }}`);
	assert.equal(restored.has("restore-keys"), false);
	assert.equal(
		restored.get("key"),
		`pnpm-verification-v1-\${{ runner.os }}-\${{ runner.arch }}-\${{ steps.pnpm.outputs.version }}-\${{ hashFiles('pnpm-lock.yaml', 'pnpm-workspace.yaml', '.npmrc') }}`,
	);
	const parsed = new Parser(
		new Lexer(String(save.get("if"))).lex().tokens,
		["inputs", "steps", "github"],
		[],
	).parse();
	for (const [event, ref, branch, outcome, hit, mode, expected] of [
		["push", "refs/heads/main", "main", "success", "false", "frozen", true],
		["push", "refs/heads/trunk", "trunk", "success", "false", "frozen", true],
		["push", "refs/heads/topic", "main", "success", "false", "frozen", false],
		["schedule", "refs/heads/main", "main", "success", "false", "frozen", false],
		["workflow_dispatch", "refs/heads/main", "main", "success", "false", "frozen", false],
		["pull_request", "refs/pull/1/merge", "main", "success", "false", "frozen", false],
		["pull_request_target", "refs/heads/main", "main", "success", "false", "frozen", false],
		["workflow_run", "refs/heads/main", "main", "success", "false", "frozen", false],
		[
			"merge_group",
			"refs/heads/gh-readonly-queue/main/pr-1",
			"main",
			"success",
			"false",
			"frozen",
			false,
		],
		["workflow_dispatch", "refs/heads/topic", "main", "success", "false", "frozen", false],
		["push", "refs/heads/main", "main", "failure", "false", "frozen", false],
		["push", "refs/heads/main", "main", "skipped", "false", "frozen", false],
		["push", "refs/heads/main", "main", "success", "true", "frozen", false],
		["push", "refs/heads/main", "main", "success", "false", "none", false],
	] as const) {
		const context: unknown = JSON.parse(
			JSON.stringify({
				inputs: { install: mode },
				steps: {
					"pnpm-install": { outcome },
					"pnpm-verification-cache": { outputs: { "cache-hit": hit } },
				},
				github: { ref, event_name: event, event: { repository: { default_branch: branch } } },
			}),
			data.reviver,
		);
		assert.ok(context instanceof data.Dictionary);
		assert.equal(
			new Evaluator(parsed, context).evaluate().coerceString(),
			String(expected),
			`${event} ${ref} ${outcome} ${hit} ${mode}`,
		);
	}
});

void test("setup-node finds the pinned Node in a cache that only a main push saves", async () => {
	const action = parseDocument(
		await readFile(".github/actions/setup-toolchain/action.yml", "utf8"),
	);
	const steps = action.getIn(["runs", "steps"]);
	assert.ok(isSeq(steps));
	const restore = namedStep(action, ["runs"], "Restore Node.js");
	const save = namedStep(action, ["runs"], "Save Node.js");
	const node = steps.items.find(
		(entry) => isMap(entry) && String(entry.get("uses")).startsWith("actions/setup-node@"),
	);
	assert.ok(steps.items.indexOf(restore) < steps.items.indexOf(node));
	assert.ok(steps.items.indexOf(node) < steps.items.indexOf(save));
	assert.equal(restore.has("if"), false, "every job that installs Node restores it");
	assert.match(String(restore.get("uses")), /^actions\/cache\/restore@/u);
	assert.match(String(save.get("uses")), /^actions\/cache\/save@/u);
	assert.deepEqual(stepInputs(save).toJSON(), stepInputs(restore).toJSON());
	// The version's directory holds the install and the marker file that setup-node looks for beside it.
	assert.deepEqual(stepInputs(restore).toJSON(), {
		path: `\${{ runner.tool_cache }}/node/\${{ steps.node.outputs.version }}`,
		key: `node-v1-\${{ runner.os }}-\${{ runner.arch }}-\${{ steps.node.outputs.version }}`,
	});
	const parsed = new Parser(
		new Lexer(String(save.get("if"))).lex().tokens,
		["steps", "github"],
		[],
	).parse();
	for (const [event, ref, hit, expected] of [
		["push", "refs/heads/main", "false", true],
		["push", "refs/heads/main", "true", false],
		["push", "refs/heads/topic", "false", false],
		["pull_request", "refs/pull/1/merge", "false", false],
		["merge_group", "refs/heads/gh-readonly-queue/main/pr-1", "false", false],
		["workflow_dispatch", "refs/heads/main", "false", false],
	] as const) {
		const context: unknown = JSON.parse(
			JSON.stringify({
				steps: { "node-cache": { outputs: { "cache-hit": hit } } },
				github: { ref, event_name: event, event: { repository: { default_branch: "main" } } },
			}),
			data.reviver,
		);
		assert.ok(context instanceof data.Dictionary);
		assert.equal(
			new Evaluator(parsed, context).evaluate().coerceString(),
			String(expected),
			`${event} ${ref} ${hit}`,
		);
	}
});

void test("only a successful main push saves the pnpm store, and setup-node saves none", async () => {
	const action = parseDocument(
		await readFile(".github/actions/setup-toolchain/action.yml", "utf8"),
	);
	const actionPath = ["runs"];
	const steps = action.getIn(["runs", "steps"]);
	assert.ok(isSeq(steps));
	const node = steps.items.find(
		(entry) => isMap(entry) && String(entry.get("uses")).startsWith("actions/setup-node@"),
	);
	assert.ok(isMap(node));
	assert.equal(stepInputs(node).has("cache"), false, "setup-node saves its cache from any ref");
	const locate = namedStep(action, actionPath, "Locate pnpm store");
	const restore = namedStep(action, actionPath, "Restore pnpm store");
	const install = namedStep(action, actionPath, "Install dependencies");
	const save = namedStep(action, actionPath, "Save pnpm store");
	assert.ok(steps.items.indexOf(node) < steps.items.indexOf(locate));
	assert.ok(steps.items.indexOf(locate) < steps.items.indexOf(restore));
	assert.ok(steps.items.indexOf(restore) < steps.items.indexOf(install));
	assert.ok(steps.items.indexOf(install) < steps.items.indexOf(save));
	assert.equal(restore.get("if"), "inputs.install == 'frozen'");
	assert.match(String(restore.get("uses")), /^actions\/cache\/restore@/u);
	assert.match(String(save.get("uses")), /^actions\/cache\/save@/u);
	assert.deepEqual(stepInputs(save).toJSON(), stepInputs(restore).toJSON());
	const parsed = new Parser(
		new Lexer(String(save.get("if"))).lex().tokens,
		["inputs", "steps", "github"],
		[],
	).parse();
	for (const [event, ref, outcome, hit, mode, expected] of [
		["push", "refs/heads/main", "success", "false", "frozen", true],
		["push", "refs/heads/main", "success", "true", "frozen", false],
		["push", "refs/heads/main", "failure", "false", "frozen", false],
		["push", "refs/heads/main", "success", "false", "none", false],
		["push", "refs/heads/topic", "success", "false", "frozen", false],
		["merge_group", "refs/heads/gh-readonly-queue/main/pr-1", "success", "false", "frozen", false],
		["pull_request", "refs/pull/1/merge", "success", "false", "frozen", false],
		["workflow_dispatch", "refs/heads/main", "success", "false", "frozen", false],
	] as const) {
		const context: unknown = JSON.parse(
			JSON.stringify({
				inputs: { install: mode },
				steps: {
					"pnpm-install": { outcome },
					"pnpm-store-cache": { outputs: { "cache-hit": hit } },
				},
				github: { ref, event_name: event, event: { repository: { default_branch: "main" } } },
			}),
			data.reviver,
		);
		assert.ok(context instanceof data.Dictionary);
		assert.equal(
			new Evaluator(parsed, context).evaluate().coerceString(),
			String(expected),
			`${event} ${ref} ${outcome} ${hit} ${mode}`,
		);
	}
});

void test("a pinned CI tool is saved only from the default branch", async () => {
	const action = parseDocument(await readFile(".github/actions/setup-ci-tool/action.yml", "utf8"));
	const save = namedStep(action, ["runs"], "Save verified tool bytes");
	const parsed = new Parser(
		new Lexer(String(save.get("if"))).lex().tokens,
		["inputs", "steps", "github"],
		[],
	).parse();
	for (const [ref, expected] of [
		["refs/heads/main", true],
		["refs/heads/gh-readonly-queue/main/pr-1", false],
		["refs/pull/1/merge", false],
	] as const) {
		const context: unknown = JSON.parse(
			JSON.stringify({
				inputs: { cache: "true" },
				steps: {
					resolve: { outputs: { verified: "true", cacheable: "true", source: "upstream" } },
					restore: { outputs: { "cache-hit": "false" } },
				},
				github: { ref, event: { repository: { default_branch: "main" } } },
			}),
			data.reviver,
		);
		assert.ok(context instanceof data.Dictionary);
		assert.equal(new Evaluator(parsed, context).evaluate().coerceString(), String(expected), ref);
	}
});

void test(
	"a layer of a stack and a draft say which story checks they left out",
	{ skip: !bashRunsRunnerSteps() },
	async () => {
		const workflow = parseDocument(
			await readFile(".github/workflows/ci-quality-gates.yml", "utf8"),
		);
		const command = runScript(
			workflow,
			["jobs", "webapp-storybook-build"],
			"Name the checks that this run leaves out",
		);
		const summary = path.join(await mkdtemp(path.join(tmpdir(), "stories-summary-")), "summary");
		for (const [light, reason] of [
			["true", "is a layer of a stack"],
			["false", "is a draft"],
		] as const) {
			await writeFile(summary, "");
			const result = await runStep(command, { LIGHT_TIER: light, GITHUB_STEP_SUMMARY: summary });
			assert.equal(result.failed, false, result.diagnosis);
			const written = await readFile(summary, "utf8");
			assert.match(written, /interaction tests did not run/u);
			assert.ok(written.includes(reason), written);
		}
	},
);

/** The commands of `test:webapp:stories` in a process with this shard. `vite.config.ts` reads it once, at load. */
function storyTestCommands(shard: string | undefined): readonly string[] {
	const { HEPHAESTUS_NODE_TEST_SHARD: _own, ...env } = process.env;
	const program = `const { commandsOf, loadTasks } = await import(${JSON.stringify(import.meta.resolve("./lib/task-graph.ts"))});
console.log(JSON.stringify(commandsOf((await loadTasks())["test:webapp:stories"])));`;
	const loaded = spawnSync(process.execPath, ["--input-type=module", "--eval", program], {
		encoding: "utf8",
		env: shard === undefined ? env : { ...env, HEPHAESTUS_NODE_TEST_SHARD: shard },
	});
	assert.equal(loaded.status, 0, loaded.stderr);
	return asStringArray(JSON.parse(loaded.stdout), "commands");
}

void test("the two halves of the story tests run every story once, and each fails under its own name", async () => {
	const workflow = parseDocument(await readFile(".github/workflows/ci-quality-gates.yml", "utf8"));
	const jobs = asRecord(asRecord(workflow.toJS(), "workflow").jobs, "jobs");
	const halves = Object.entries(jobs)
		.map(([key, value]) => [key, asRecord(value, key)] as const)
		.filter(([, half]) => isRecord(half.env) && half.env.STORY_HALF !== undefined);
	assert.deepEqual(
		halves.map(([key, half]) => [key, half.name, asRecord(half.env, key).STORY_HALF]),
		[
			["webapp-stories-1", "Webapp stories (1 of 2)", "1"],
			["webapp-stories-2", "Webapp stories (2 of 2)", "2"],
		],
	);
	for (const [key, half] of halves) {
		assert.equal(half["continue-on-error"], undefined, key);
		// A half that waits for no other job reports only its own faults.
		assert.equal(half.needs, undefined, key);
		const steps = asArray(half.steps, key).map((item) => asRecord(item, "step"));
		const tests = steps.find((item) => item.id === "tests");
		assert.equal(tests?.["continue-on-error"], undefined, key);
		assert.equal(
			asRecord(tests?.env, "tests env").HEPHAESTUS_NODE_TEST_SHARD,
			`\${{ env.STORY_HALF }}/2`,
		);
		assert.match(
			asString(tests?.run, "tests command"),
			/node scripts\/ci-browser\.ts vp run test:webapp:stories$/u,
		);
	}
	// The shard must reach Vitest: without it each half would run every story.
	for (const [shard, editorCheck] of [
		["1/2", false],
		["2/2", true],
		[undefined, true],
	] as const) {
		const commands = storyTestCommands(shard);
		assert.ok(
			commands.includes(`vp run --filter webapp test:storybook --shard=${shard ?? "1/1"}`),
			commands.join("\n"),
		);
		assert.equal(
			commands.some((command) => command.includes("check-code-editor-runtime.ts")),
			editorCheck,
			String(shard),
		);
	}
});

/** Whether a step of Webapp Storybook build runs for these workflow inputs, after the steps before it. */
function storiesStepRuns(item: unknown, inputs: Record<string, string>): boolean {
	assert.ok(isMap(item));
	const condition = item.get("if");
	if (condition === undefined) {
		return true;
	}
	const functions = [
		{ name: "always", minArgs: 0, maxArgs: 0, call: () => new data.BooleanData(true) },
		{ name: "cancelled", minArgs: 0, maxArgs: 0, call: () => new data.BooleanData(false) },
		{ name: "success", minArgs: 0, maxArgs: 0, call: () => new data.BooleanData(true) },
	];
	const source = asString(condition, "step condition").replaceAll(/^\$\{\{\s*|\s*\}\}$/gu, "");
	const context: unknown = JSON.parse(
		JSON.stringify({
			inputs,
			github: { event_name: "pull_request" },
			env: {},
			steps: {
				checkout: { outcome: "success" },
				build: { outcome: "success" },
			},
		}),
		data.reviver,
	);
	assert.ok(context instanceof data.Dictionary);
	const parsed = new Parser(
		new Lexer(source).lex().tokens,
		["inputs", "github", "env", "steps"],
		functions,
	).parse();
	return (
		new Evaluator(parsed, context, new Map(functions.map((entry) => [entry.name, entry])))
			.evaluate()
			.coerceString() === "true"
	);
}

function stepLabel(item: unknown): string {
	assert.ok(isMap(item));
	return String(item.get("name") ?? item.get("uses"));
}

void test("the required stories job checks the built components without the preview service", async () => {
	const workflow = parseDocument(await readFile(".github/workflows/ci-quality-gates.yml", "utf8"));
	const storiesPath = ["jobs", "webapp-storybook-build"];
	const renderStep = namedStep(workflow, storiesPath, "Check affected story renders");
	assert.equal(renderStep.get("continue-on-error"), undefined);
	// A stale asset must not hide a broken story.
	assert.equal(
		renderStep.get("if"),
		`\${{ !cancelled() && steps.build.outcome == 'success' && inputs.light_tier != 'true' && inputs.draft_tier != 'true' }}`,
	);
	assert.equal(workflow.getIn([...storiesPath, "continue-on-error"]), undefined);
	const command = runScript(workflow, storiesPath, "Check affected story renders");
	assert.match(command, /git diff --no-renames -z --name-only/u);
	assert.match(
		command.trim(),
		/node scripts\/ci-browser\.ts node scripts\/visual-review\.ts check webapp\/storybook-static \S+ --concurrency "\$\(nproc\)"$/u,
	);
});

void test("a layer of a stack and a draft build their Storybook and defer the browser checks", async () => {
	const workflow = parseDocument(await readFile(".github/workflows/ci-quality-gates.yml", "utf8"));
	const jobPath = ["jobs", "webapp-storybook-build"];
	const steps = workflow.getIn([...jobPath, "steps"]);
	assert.ok(isSeq(steps));
	const testOnly = new Set([
		"./.github/actions/setup-browsers",
		"Check the generated assets",
		"Check affected story renders",
	]);
	for (const [light, draft] of [
		["false", "false"],
		["true", "false"],
		["false", "true"],
	] as const) {
		const inputs = {
			should_skip: "false",
			webapp_changed: "true",
			light_tier: light,
			draft_tier: draft,
		};
		const full = light !== "true" && draft !== "true";
		const runs = (name: string) => jobRuns(workflow, name, "pull_request", {}, false, inputs);
		assert.equal(runs("webapp-storybook-build"), true);
		assert.equal(runs("webapp-stories-1"), full);
		assert.equal(runs("webapp-stories-2"), full);
		for (const item of steps.items) {
			const name = stepLabel(item);
			// The second checkout is only for a first one that failed.
			if (isMap(item) && String(item.get("if")).startsWith("steps.checkout.")) {
				assert.equal(storiesStepRuns(item, inputs), false);
				continue;
			}
			assert.equal(
				storiesStepRuns(item, inputs),
				name === "Name the checks that this run leaves out" ? !full : full || !testOnly.has(name),
				`light ${light}, draft ${draft}: ${name}`,
			);
		}
	}
});

void test("a pull request runs the chart and the latest k3s on amd64; the queue adds the floor and kind; only the nightly run adds arm64", async () => {
	const kubernetes = parseDocument(await readFile(".github/workflows/ci-kubernetes.yml", "utf8"));
	const cicd = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
	const queue = String(cicd.getIn(["jobs", "Kubernetes", "with", "queue"]));
	assert.equal(queue, `\${{ needs.detect-changes.outputs.queue-tier == 'true' }}`);
	for (const full of ["true", "false"]) {
		assert.equal(
			expandExpressions(queue, {
				needs: { "detect-changes": { outputs: { "queue-tier": full } } },
			}),
			full,
		);
	}
	// A push that a merge group tested runs no leg; a push with no merge-group run, such as a direct
	// push, runs them all. The nightly run on main runs every leg on the newest build that passed CI.
	assert.match(
		String(cicd.getIn(["jobs", "Kubernetes", "if"])),
		/github\.event_name == 'push' && needs\.detect-changes\.outputs\.queue-run == ''/u,
	);
	const nightly = parseDocument(await readFile(".github/workflows/kubernetes-nightly.yml", "utf8"));
	assert.ok(isMap(nightly.getIn(["on", "schedule", 0])));
	assert.equal(
		nightly.getIn(["jobs", "Kubernetes", "uses"]),
		"./.github/workflows/ci-kubernetes.yml",
	);
	assert.equal(nightly.getIn(["jobs", "Kubernetes", "with", "queue"]), true);
	assert.equal(nightly.getIn(["jobs", "Kubernetes", "with", "arm64"]), true);
	// arm64 runners are scarce, so the merge queue leaves the arm64 leg to the nightly run.
	assert.equal(cicd.getIn(["jobs", "Kubernetes", "with", "arm64"]), undefined);
	assert.equal(
		nightly.getIn(["jobs", "Kubernetes", "with", "ref"]),
		nightly.getIn(["jobs", "Kubernetes", "with", "commit"]),
	);
	// The sandbox footprint benchmark: on the tested main build only, read-only, and it yields to the
	// merge queue by skipping instead of failing.
	const triggers = nightly.get("on");
	assert.ok(isMap(triggers));
	assert.deepEqual(
		triggers.items.map((pair) => String(pair.key)),
		["schedule", "workflow_dispatch"],
	);
	assert.equal(nightly.getIn(["jobs", "footprint", "needs"]), "build");
	const footprintPermissions = nightly.getIn(["jobs", "footprint", "permissions"]);
	assert.ok(isMap(footprintPermissions));
	assert.deepEqual(asRecord(footprintPermissions.toJSON(), "footprint permissions"), {
		actions: "read",
		contents: "read",
	});
	const footprintSteps = nightly.getIn(["jobs", "footprint", "steps"]);
	assert.ok(isSeq(footprintSteps));
	const footprint = footprintSteps.items.filter(isMap);
	const queueIndex = footprint.findIndex((entry) => entry.get("id") === "queue");
	assert.ok(queueIndex > 0, "the footprint job waits for the merge queue");
	assert.doesNotMatch(String(footprint[queueIndex]?.get("run")), /exit 1/u, "a busy queue skips");
	for (const entry of footprint.slice(queueIndex + 1)) {
		assert.match(String(entry.get("if")), /steps\.queue\.outputs\.run == 'true'/u);
	}
	assert.match(
		String(footprint.at(-1)?.get("if")),
		/^always\(\) && /u,
		"the logs survive a failure",
	);
	const minors = ["1.35", "1.37"];
	assert.deepEqual(clusterLegs(false), ["k3d 1.37 amd64"]);
	assert.deepEqual(clusterLegs(false, true), ["k3d 1.37 amd64"]);
	// The floor is the version of the cluster that the first operator runs (ADR 0060), so kind with
	// Calico runs there.
	assert.deepEqual(clusterLegs(true), [
		"k3d 1.35 amd64",
		"k3d 1.37 amd64",
		"drills 1.37 amd64",
		"calico 1.35 amd64",
	]);
	assert.deepEqual(clusterLegs(true, true), [
		"k3d 1.35 amd64",
		"k3d 1.35 arm64",
		"k3d 1.37 amd64",
		"drills 1.37 amd64",
		"calico 1.35 amd64",
	]);
	assert.deepEqual(clusterLegs(true, false, false), ["k3d 1.37 amd64", "drills 1.37 amd64"]);
	// The nightly run names no selection, so it takes the default and runs every leg.
	assert.equal(nightly.hasIn(["jobs", "Kubernetes", "with", "variants"]), false);
	assert.equal(kubernetes.getIn(["on", "workflow_call", "inputs", "variants", "default"]), true);
	for (const caller of [cicd, nightly]) {
		assert.equal(caller.hasIn(["jobs", "Kubernetes", "strategy"]), false);
		assert.equal(caller.getIn(["jobs", "Kubernetes", "name"]), "Kubernetes");
	}

	// kubeconform validates the render on the lowest and the latest minor of the legs.
	const schemaSteps = kubernetes.getIn(["jobs", "k3d", "steps"]);
	assert.ok(isSeq(schemaSteps));
	const lintStep = schemaSteps.items.find(
		(item) => isMap(item) && String(item.get("name")).startsWith("Lint the chart"),
	);
	assert.ok(isMap(lintStep));
	const versions = minors.map((minor) => `${minor}.0`);
	assert.match(
		String(lintStep.get("run")),
		new RegExp(`for version in ${versions.join(" ").replaceAll(".", String.raw`\.`)}; do`, "u"),
	);
	const schemas = await readdir("scripts/kubernetes-schemas");
	assert.deepEqual(
		schemas.filter((name) => name.startsWith("v")).toSorted(),
		versions.map((version) => `v${version}`),
	);
});

/** The command of a named step in a job of the cluster workflow. */
function stepCommand(
	kubernetes: ReturnType<typeof parseDocument>,
	key: string,
	name: string,
): string {
	return asString(namedStep(kubernetes, ["jobs", key], name).get("run"), `${key}: ${name}`);
}

/** A step that installs or upgrades must add the same gVisor flags as the install of `k3d`. */
function assertSandboxesUseGvisor(
	kubernetes: ReturnType<typeof parseDocument>,
	command: string,
): void {
	const flags =
		/^if \[ "\$GVISOR" = true \]; then PROFILES="\$PROFILES .*runtimeClassName=gvisor.*$/mu;
	const added = flags.exec(command)?.[0];
	assert.ok(added !== undefined, "the step gives its sandboxes gVisor");
	assert.equal(added, flags.exec(stepCommand(kubernetes, "k3d", "Install and verify"))?.[0]);
}

void test("the queue runs roll, while nightly and dispatch add eviction", async () => {
	const kubernetes = parseDocument(await readFile(".github/workflows/ci-kubernetes.yml", "utf8"));
	const jobs = kubernetes.get("jobs");
	assert.ok(isMap(jobs));
	for (const event of [
		"pull_request",
		"merge_group",
		"workflow_dispatch",
		"schedule",
		"workflow_run",
		"push",
	]) {
		for (const queue of [false, true]) {
			assert.equal(jobRuns(kubernetes, "k3d-drills", event, {}, false, { queue }), queue);
			for (const key of ["k3d", "k3d-drills", "k3d-restore", "k3d-1-35-amd64", "k3d-1-35-arm64"]) {
				const localEnv = jobs.getIn([key, "env"]);
				assert.ok(isMap(localEnv));
				const jobValues = asRecord(localEnv.toJSON(), `${key} environment`);
				const environment = Object.fromEntries(
					Object.entries(jobValues).map(
						([name, value]) =>
							[name, expandExpressions(value, { github: { event_name: event } })] as const,
					),
				);
				const steps = jobs.getIn([key, "steps"]);
				assert.ok(isSeq(steps));
				const selected = (name: string, eviction = true) => {
					const worker = namedStep(kubernetes, ["jobs", key], name);
					const condition = asString(
						worker.get("if") ?? "true",
						"cluster step condition",
					).replaceAll(/^\$\{\{\s*|\s*\}\}$/gu, "");
					return (
						expandExpressions(`\${{ ${condition} }}`, {
							env: environment,
							inputs: {
								"backup-drill": true,
								"eviction-drill": eviction,
								"history-drill": true,
							},
							github: { event_name: event },
						}) === "true"
					);
				};
				const drills = key === "k3d-drills";
				assert.equal(
					selected("Verify kubelet memory eviction order on a disposable node", false),
					false,
				);
				assert.equal(selected("Keep a TURN run in its sandbox through a server roll"), drills);
				assert.equal(
					selected("Verify kubelet memory eviction order on a disposable node"),
					drills && event !== "pull_request" && event !== "merge_group",
				);
				const restore = key === "k3d-restore";
				for (const name of ["Install and verify", "Upgrade", "Verify the upgrade"]) {
					assert.equal(selected(name), !drills && !restore);
				}
				assert.equal(
					selected("Start a sandbox on a new node without an image pull"),
					key === "k3d",
				);
				assert.equal(selected("Back up, then restore to a point in time"), restore);
				assert.equal(
					selected("Record release history through a restart and two rollbacks"),
					key === "k3d",
				);
			}
		}
	}
	const drillJob = jobs.get("k3d-drills");
	assert.ok(isMap(drillJob));
	assert.equal(drillJob.has("needs"), false, "the drill cluster starts alongside qualification");
	const permissions = drillJob.get("permissions");
	assert.ok(isMap(permissions));
	assert.deepEqual(permissions.toJSON(), { contents: "read", packages: "read" });
	const steps = drillJob.get("steps");
	assert.ok(isSeq(steps));
	const position = (name: string) =>
		steps.items.findIndex((item) => isMap(item) && item.get("name") === name);
	const joins = steps.items.flatMap((item, index) =>
		isMap(item) && item.get("wait-all") === true ? [index] : [],
	);
	const nodeCheck = "Start a sandbox on a new node without an image pull";
	assert.equal(namedStep(kubernetes, ["jobs", "k3d"], nodeCheck).get("background"), true);
	assert.ok(position("Install and verify") < position(nodeCheck));
	assert.ok(position(nodeCheck) < position("Upgrade"));
	assert.ok(
		joins.some((join) => position("Upgrade") < join && join < position("Verify the upgrade")),
		"the new node must be gone before the check that opens the sandbox boundary",
	);
	const upgrade = stepCommand(kubernetes, "k3d", "Upgrade");
	assert.match(
		upgrade,
		/^node scripts\/kubernetes-cluster\.ts upgrade --work "[^"]+" \$PROFILES /mu,
	);
	assertSandboxesUseGvisor(kubernetes, upgrade);
	const join = joins.at(-1) ?? -1;
	for (const name of [
		"Keep a TURN run in its sandbox through a server roll",
		"Verify kubelet memory eviction order on a disposable node",
	]) {
		const index = position(name);
		const worker = namedStep(kubernetes, ["jobs", "k3d-drills"], name);
		assert.equal(worker.get("background"), true);
		assert.equal(worker.has("continue-on-error"), false);
		assert.ok(index < join, "both native results must join before the job passes");
	}
	// One command runs both drills on one install, so a dropped name would drop a drill without a failure.
	const drills = stepCommand(
		kubernetes,
		"k3d-drills",
		"Keep a TURN run in its sandbox through a server roll",
	);
	assert.match(
		drills,
		/^node scripts\/kubernetes-cluster\.ts turn-roll turn-removal --work "[^"]+" \$PROFILES /mu,
	);
	assertSandboxesUseGvisor(kubernetes, drills);
	const cicd = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
	const filter = step(cicd, ["jobs", "detect-changes"], "dorny/paths-filter");
	const filters = asRecord(parseDocument(String(filter.get("filters"))).toJSON(), "CI filters");
	assert.ok(
		asArray(filters.kubernetes, "Kubernetes paths").includes("scripts/kubernetes-memory-drill.ts"),
		"an eviction-drill change must select its blocking cluster jobs",
	);
	// The deletion of a question, and the model request after it. The removal drill proves both on a cluster.
	const clusterPaths = asArray(filters.kubernetes, "Kubernetes paths").map((entry) =>
		asString(entry, "path"),
	);
	const sources = await posixGlob("server/application/src/main/**/*.{java,ts}");
	for (const name of [
		"mentor/conversation/ConversationDeletions.java",
		"mentor/runtime/MentorEffectErasure.java",
		"agentruns/run/AgentRuns.java",
		"agentruns/run/AgentRunRepository.java",
		"resources/agent/turn.ts",
	]) {
		const source = sources.find((file) => file.endsWith(`/${name}`));
		assert.ok(source !== undefined, name);
		assert.ok(
			clusterPaths.some((pattern) => minimatch(source, pattern)),
			name,
		);
	}
	assert.equal(cicd.getIn(["jobs", "Release-preflight", "permissions", "actions"]), "read");
	const preflight = cicd.getIn(["jobs", "Release-preflight", "steps"]);
	assert.ok(isSeq(preflight));
	assert.ok(
		preflight.items.some(
			(item) => isMap(item) && item.get("run") === "node scripts/check-nightly-kubernetes.ts",
		),
	);
});

void test("replacement-storage recovery runs nightly and in each cluster run of a relevant pull request or merge group", async () => {
	const source = await readFile(".github/workflows/cicd.yml", "utf8");
	const cicd = parseDocument(source);
	const nightly = parseDocument(await readFile(".github/workflows/kubernetes-nightly.yml", "utf8"));
	const kubernetes = parseDocument(await readFile(".github/workflows/ci-kubernetes.yml", "utf8"));
	const recoveryPatterns: unknown = parseDocument(pathFilter(source, "kubernetes-recovery")).get(
		"kubernetes-recovery",
	);
	assert.ok(isSeq(recoveryPatterns));
	const patterns = asArray(recoveryPatterns.toJSON(), "recovery paths").map((entry) =>
		asString(entry, "path"),
	);
	const selector = asString(
		cicd.getIn(["jobs", "detect-changes", "outputs", "kubernetes-recovery"]),
		"recovery selector",
	);
	const input = cicd.getIn(["jobs", "Kubernetes", "with", "backup-drill"]);
	// The step of that job is the subject of the test above. Here, the input decides whether the job runs.
	const recovers = (event: string, enabled: unknown) =>
		jobRuns(kubernetes, "k3d-restore", event, {}, false, {
			queue: event !== "pull_request",
			"backup-drill": enabled,
		});
	for (const [file, relevant] of [
		["deploy/chart/hephaestus/templates/postgresql-backup.yaml", true],
		["deploy/chart/hephaestus/templates/networkpolicy.yaml", true],
		["docker/postgres/Dockerfile", true],
		["scripts/kubernetes-cluster.ts", true],
		[".github/workflows/ci-kubernetes.yml", true],
		[".github/workflows/kubernetes-nightly.yml", true],
		[".github/workflows/cicd.yml", false],
		["webapp/src/routes/index.tsx", false],
		["server/application/src/main/java/example/Service.java", false],
		["docs/admin/backup-restore.mdx", false],
	] as const) {
		const changed = String(patterns.some((pattern) => minimatch(file, pattern)));
		assert.equal(changed, String(relevant), file);
		for (const event of ["pull_request", "merge_group", "push", "workflow_dispatch"]) {
			const selected = evaluateTierOutput(selector, event, {
				filter: { "kubernetes-recovery": changed },
			});
			const enabled = expandExpressions(input, {
				needs: { "detect-changes": { outputs: { "kubernetes-recovery": selected } } },
			});
			assert.equal(
				enabled,
				String(relevant && ["pull_request", "merge_group"].includes(event)),
				`${event}: ${file}`,
			);
			assert.equal(recovers(event, enabled === "true"), enabled === "true");
		}
	}
	const enabled = nightly.getIn(["jobs", "Kubernetes", "with", "backup-drill"]);
	assert.equal(enabled, true);
	assert.equal(recovers("schedule", enabled), true);
	assert.deepEqual(
		clusterMatrix(true, false, true, true).include.filter((leg) => leg.leg === "restore"),
		[{ leg: "restore", minor: "1.37", arch: "amd64" }],
	);
	for (const key of [["runs-on"], ["env", "NODE_IMAGE"], ["env", "PROFILES"], ["env", "GVISOR"]]) {
		const value = kubernetes.getIn(["jobs", "k3d-restore", ...key]);
		assert.ok(value !== undefined, key.join("."));
		assert.equal(value, kubernetes.getIn(["jobs", "k3d", ...key]), key.join("."));
	}
	const restore = stepCommand(
		kubernetes,
		"k3d-restore",
		"Back up, then restore to a point in time",
	);
	assert.match(
		restore,
		/kubernetes-cluster\.ts backup-drill --work "[^"]+" \$PROFILES /u,
		"the recovery installs the profiles of its job",
	);
	assertSandboxesUseGvisor(kubernetes, restore);
	assert.equal(
		kubernetes.getIn(["on", "workflow_call", "inputs", "backup-drill", "default"]),
		false,
	);
});

void test("the release history drill runs nightly and in each cluster run of a relevant pull request or merge group", async () => {
	const source = await readFile(".github/workflows/cicd.yml", "utf8");
	const cicd = parseDocument(source);
	const nightly = parseDocument(await readFile(".github/workflows/kubernetes-nightly.yml", "utf8"));
	const kubernetes = parseDocument(await readFile(".github/workflows/ci-kubernetes.yml", "utf8"));
	const historyPatterns: unknown = parseDocument(pathFilter(source, "release-history")).get(
		"release-history",
	);
	assert.ok(isSeq(historyPatterns));
	const patterns = asArray(historyPatterns.toJSON(), "release history paths").map((entry) =>
		asString(entry, "path"),
	);
	const kubernetesPatterns: unknown = parseDocument(pathFilter(source, "kubernetes")).get(
		"kubernetes",
	);
	assert.ok(isSeq(kubernetesPatterns));
	const selector = asString(
		cicd.getIn(["jobs", "detect-changes", "outputs", "release-history"]),
		"release history selector",
	);
	const input = cicd.getIn(["jobs", "Kubernetes", "with", "history-drill"]);
	const drill = namedStep(
		kubernetes,
		["jobs", "k3d"],
		"Record release history through a restart and two rollbacks",
	);
	for (const [file, relevant] of [
		["deploy/chart/hephaestus/templates/server.yaml", true],
		["scripts/release-history-drill.ts", true],
		[
			"server/application/src/main/java/de/tum/cit/aet/hephaestus/operations/release/kubernetes/KubernetesRolloutReader.java",
			true,
		],
		["deploy/chart/hephaestus/templates/networkpolicy.yaml", false],
		["webapp/src/routes/index.tsx", false],
	] as const) {
		const changed = String(patterns.some((pattern) => minimatch(file, pattern)));
		assert.equal(changed, String(relevant), file);
		if (relevant) {
			// The drill runs on the Kubernetes legs, so each of its inputs must also start them.
			assert.ok(
				asArray(kubernetesPatterns.toJSON(), "Kubernetes paths").some((pattern) =>
					minimatch(file, asString(pattern, "path")),
				),
				file,
			);
		}
		for (const event of ["pull_request", "merge_group", "push", "workflow_dispatch"]) {
			const selected = evaluateTierOutput(selector, event, {
				filter: { "release-history": changed },
			});
			const enabled = expandExpressions(input, {
				needs: { "detect-changes": { outputs: { "release-history": selected } } },
			});
			assert.equal(
				enabled,
				String(relevant && ["pull_request", "merge_group"].includes(event)),
				`${event}: ${file}`,
			);
			assert.equal(
				evaluateLeg(drill.get("if"), event === "merge_group", {
					minor: "1.37",
					arch: "amd64",
					"history-drill": enabled === "true",
				}),
				enabled,
			);
		}
	}
	const enabled = nightly.getIn(["jobs", "Kubernetes", "with", "history-drill"]);
	assert.equal(enabled, true);
	assert.deepEqual(
		clusterMatrix(true, true)
			.include.filter((leg) => leg.leg === "k3d")
			.filter(
				(leg) =>
					evaluateLeg(drill.get("if"), true, { ...leg, "history-drill": enabled }) === "true",
			)
			.map((leg) => `${leg.minor} ${leg.arch}`),
		["1.37 amd64"],
	);
	assert.equal(
		kubernetes.getIn(["on", "workflow_call", "inputs", "history-drill", "default"]),
		false,
	);
});

void test("only what publishes waits for the one Security scan, and the gate needs it on every event", async () => {
	const workflow = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
	assert.deepEqual(needsOf(workflow, "Security"), ["detect-changes"]);
	assert.ok(needsOf(workflow, "all-ci-passed").includes("Security"));
	for (const leg of PUBLISHED_IMAGE_LEGS) {
		assert.ok(needsClosure(workflow, leg).has("Security"), leg);
	}
	const jobs = asRecord(asRecord(workflow.toJSON(), "cicd.yml").jobs, "cicd.yml jobs");
	for (const leg of LEGS_BESIDE_SECURITY) {
		assert.ok(!needsClosure(workflow, leg).has("Security"), leg);
		// It runs a tree that the scan can still refuse, so it gets no secret and no right to write. A
		// called workflow cannot ask for more than its caller grants.
		const { permissions, secrets } = asRecord(jobs[leg], leg);
		assert.deepEqual(
			Object.values(asRecord(permissions, `${leg} permissions`)).filter(
				(right) => right !== "read",
			),
			[],
			leg,
		);
		assert.equal(secrets, undefined, leg);
	}
	for (const event of ["merge_group", "pull_request", "push", "workflow_dispatch"]) {
		for (const security of ["success", "failure", "cancelled"]) {
			const run = simulateRun(workflow, event, security);
			assert.equal(run.Security, security, event);
			for (const leg of PUBLISHED_IMAGE_LEGS) {
				assert.equal(
					run[leg],
					security === "success" ? "success" : "skipped",
					`${event} ${security}: ${leg}`,
				);
			}
			for (const leg of LEGS_BESIDE_SECURITY) {
				assert.equal(run[leg], "success", `${event} ${security}: ${leg}`);
			}
			assert.equal(run["vulnerability-database"], "success");
		}
	}
});

void test("a failed leg cancels its own merge-group run, and only a merge-group run", async () => {
	const source = await readFile(".github/workflows/cicd.yml", "utf8");
	const workflow = parseDocument(source);
	const gate = workflow.getIn(["jobs", "all-ci-passed", "needs"]);
	assert.ok(isSeq(gate));
	// These legs never run in a merge group, so a cancel job for them could never fire.
	const pullRequestOnly = new Set(["Changesets"]);
	assert.equal(simulateRun(workflow, "merge_group", "success").Security, "success");
	assert.equal(workflow.getIn(["jobs", "Changesets", "if"]), "github.event_name == 'pull_request'");
	const legs = gate.items
		.map(String)
		.filter((name) => name !== "detect-changes" && !pullRequestOnly.has(name));
	const jobs = asRecord(asRecord(workflow.toJSON(), "cicd.yml").jobs, "cicd.yml jobs");
	const callers = Object.entries(jobs)
		.filter(([, definition]) => isCancelWorker(asRecord(definition, "job")))
		.map(([name]) => name);
	// One cancel job per leg that the gate judges, and the gate does not wait for any of them.
	assert.deepEqual(callers.toSorted(), legs.map((leg) => `fail-fast-${leg}`).toSorted());
	for (const leg of legs) {
		const name = `fail-fast-${leg}`;
		const cancel = asRecord(jobs[name], name);
		assert.deepEqual(cancel.needs, [leg], name);
		assert.deepEqual(cancel.permissions, { actions: "write" }, name);
		assert.equal("with" in cancel || "secrets" in cancel, false, name);
		const condition = `\${{ always() && github.event_name == 'merge_group' && contains(needs.*.result, 'failure') }}`;
		assert.equal(cancel.if, condition, name);
		for (const event of ["merge_group", "pull_request", "push", "workflow_dispatch"]) {
			for (const result of ["success", "failure", "cancelled", "skipped"]) {
				for (const cancelled of [false, true]) {
					assert.equal(
						jobRuns(workflow, name, event, { [leg]: { result } }, cancelled),
						event === "merge_group" && result === "failure",
						`${name}: ${event}, leg ${result}, run cancelled: ${String(cancelled)}`,
					);
				}
			}
		}
	}
	// Without `always()` GitHub adds `success()`, which a failed leg makes false: the job never runs.
	const withoutAlways = parseDocument(source.replaceAll(`\${{ always() && `, `\${{ `));
	assert.equal(
		jobRuns(withoutAlways, "fail-fast-Docker", "merge_group", { Docker: { result: "failure" } }),
		false,
	);
});

void test("each cancel worker calls the one cancel workflow, which runs only graceful cancellation with its token", async () => {
	let count = 0;
	for (const [file, source] of await workflowSources()) {
		const workflow = asRecord(parseDocument(source).toJSON(), file);
		for (const [key, definition] of Object.entries(asRecord(workflow.jobs, "jobs"))) {
			const worker = asRecord(definition, key);
			if (!key.startsWith("fail-fast-") && worker.uses !== `./${CANCEL_WORKFLOW}`) {
				continue;
			}
			count += 1;
			assert.ok(isCancelWorker(worker), `${file}#${key}`);
			// Each caller needs only its own leg, so the cancel starts when that leg fails.
			assert.deepEqual(worker.needs, [key.replace(/^fail-fast-/u, "")], `${file}#${key}`);
			assert.deepEqual(worker.permissions, { actions: "write" }, `${file}#${key}`);
			assert.equal("with" in worker || "secrets" in worker, false, `${file}#${key}`);
		}
	}
	assert.ok(count > 0);
	const cancel = asRecord(
		parseDocument(await readFile(CANCEL_WORKFLOW, "utf8")).toJSON(),
		CANCEL_WORKFLOW,
	);
	assert.deepEqual(cancel.on, { workflow_call: null });
	assert.deepEqual(cancel.permissions, {});
	const jobs = Object.values(asRecord(cancel.jobs, "cancel jobs"));
	assert.equal(jobs.length, 1);
	const cancelJob = asRecord(jobs[0], "cancel job");
	assert.equal(cancelJob["runs-on"], "ubuntu-slim");
	assert.equal(
		cancelJob.if,
		`\${{ always() }}`,
		"the caller decided; an implicit success() must not skip",
	);
	assert.equal(cancelJob.needs, undefined);
	assert.deepEqual(cancelJob.permissions, { actions: "write" });
	const steps = asArray(cancelJob.steps, "cancel steps");
	assert.equal(steps.length, 1);
	const cancelStep = asRecord(steps[0], "cancel step");
	assert.equal(cancelStep.run, 'gh run cancel "$RUN_ID" --repo "$GITHUB_REPOSITORY"');
	assert.equal(cancelStep.uses, undefined);
	assert.deepEqual(cancelStep.env, {
		GH_TOKEN: `\${{ github.token }}`,
		RUN_ID: `\${{ github.run_id }}`,
	});
});

void test("no workflow, action or script force-cancels a run", async () => {
	// This file names the forbidden forms in the patterns below.
	const scripts = await posixGlob("scripts/**/*.ts");
	const files = [
		...(await posixGlob(".github/**/*.{yml,yaml}")),
		...scripts.filter((file) => file !== "scripts/ci-contract-merge-queue.test.ts"),
	];
	for (const [file, source] of await readSources(files)) {
		// The REST path, the Octokit method and the GraphQL-style name; prose may still name a force-cancel.
		assert.doesNotMatch(source, /\/force-cancel\b|forceCancel|force_cancel/iu, file);
		assert.doesNotMatch(source, /run cancel\b[\s\S]{0,200}--force/u, file);
	}
});

void test("a stage workflow holds no cancel job: the caller cancels when the stage fails", async () => {
	// docs/contributor/ci-cd.mdx § Fail fast in the merge queue: one cancel job per stage, in cicd.yml.
	for (const file of [
		"ci-quality-gates.yml",
		"ci-build.yml",
		"ci-browser-tests.yml",
		"ci-tests.yml",
		"ci-images.yml",
		"reusable-docker-build.yml",
		"ci-kubernetes.yml",
	]) {
		const workflow = parseDocument(await readFile(`.github/workflows/${file}`, "utf8"));
		const jobs = asRecord(asRecord(workflow.toJSON(), file).jobs, "jobs");
		for (const [key, definition] of Object.entries(jobs)) {
			const worker = asRecord(definition, key);
			assert.equal(isCancelWorker(worker) || key.startsWith("fail-fast-"), false, `${file}#${key}`);
			assert.equal(writesActions(worker.permissions), false, `${file}#${key}`);
		}
	}
	const ci = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
	assert.deepEqual(serverShards(ci, false), [...SERVER_TIERS, "review"]);
	assert.deepEqual(serverShards(ci, true), [...SERVER_TIERS, ...integrationShards()]);
});

void test("each called job asks for no more than its caller's permission ceiling", async () => {
	// GitHub refuses to start a run whose called job asks for more: the run reports a startup failure.
	const levels = ["none", "read", "write"];
	const level = (permissions: unknown, scope: string): number => {
		if (permissions === "write-all") {
			return 2;
		}
		if (permissions === "read-all") {
			return 1;
		}
		const value = isRecord(permissions) ? permissions[scope] : undefined;
		return typeof value === "string" ? levels.indexOf(value) : 0;
	};
	let calls = 0;
	for (const [file, source] of await workflowSources()) {
		const workflow = asRecord(parseDocument(source).toJSON(), file);
		for (const [key, definition] of Object.entries(asRecord(workflow.jobs, `${file} jobs`))) {
			const caller = asRecord(definition, key);
			if (typeof caller.uses !== "string" || !caller.uses.startsWith("./")) {
				continue;
			}
			calls += 1;
			const ceiling = caller.permissions ?? workflow.permissions;
			const callee = asRecord(
				parseDocument(await readFile(caller.uses.slice(2), "utf8")).toJSON(),
				caller.uses,
			);
			for (const [name, value] of Object.entries(asRecord(callee.jobs, `${caller.uses} jobs`))) {
				const { permissions } = asRecord(value, name);
				const scopes = isRecord(permissions) ? Object.keys(permissions) : [];
				for (const scope of scopes) {
					assert.ok(
						level(permissions, scope) <= level(ceiling, scope),
						`${file}#${key} -> ${caller.uses}#${name}: ${scope}`,
					);
				}
			}
		}
	}
	assert.ok(calls > 0);
});

void test("a refused or missing scan publishes nothing, and a push still signs wholly reused images", async () => {
	const building = parseDocument(await readFile(".github/workflows/ci-images.yml", "utf8"));
	const workflow = parseDocument(
		await readFile(".github/workflows/reusable-docker-build.yml", "utf8"),
	);
	// Every other job of the file scans: nothing else can write an index, a signature or a tag.
	assert.deepEqual(Object.keys(asRecord(asRecord(workflow.toJSON(), "publication").jobs, "jobs")), [
		"scan",
		"merge",
	]);
	assert.deepEqual(needsOf(workflow, "merge"), ["scan"]);
	const inputs = {
		publish: true,
		server: true,
		"scan-images": true,
		platforms: '["linux/amd64","linux/arm64"]',
		"reuse-images": "[]",
	};
	for (const result of ["success", "skipped", "failure", "cancelled"]) {
		for (const cancelled of [false, true]) {
			assert.equal(
				jobRuns(workflow, "merge", "merge_group", { scan: { result } }, cancelled, inputs),
				!cancelled && ["success", "skipped"].includes(result),
				`scan ${result}`,
			);
		}
	}
	for (const reused of [false, true]) {
		const selected = { ...inputs, "reuse-images": reused ? '["server"]' : "[]" };
		for (const key of ["build", "build-arm64"]) {
			assert.equal(jobRuns(building, key, "push", {}, false, selected), !reused);
		}
		assert.equal(jobRuns(workflow, "scan", "push", {}, false, selected), !reused);
		assert.equal(
			jobRuns(workflow, "merge", "push", { scan: { result: "skipped" } }, false, selected),
			true,
		);
	}
	// A skipped scan counts only when nothing was built, or when the release evidence scans the images.
	const select = runScript(workflow, ["jobs", "merge"], "Select the images");
	for (const [scan, delegated, reuse, refused] of [
		["success", "true", "[]", false],
		["skipped", "true", "[]", true],
		["skipped", "true", '["agent"]', true],
		["skipped", "true", '["server"]', false],
		["skipped", "false", "[]", false],
	] as const) {
		const run = await runStep(select, {
			IMAGE_NAMES: String(workflow.getIn(["env", "IMAGE_NAMES"])),
			INPUTS: JSON.stringify(inputs),
			REUSE_IMAGES: reuse,
			SCAN: scan,
			SCAN_IMAGES: delegated,
			GITHUB_ENV: devNull,
		});
		assert.equal(run.failed, refused, `scan ${scan}, scan-images ${delegated}, reused ${reuse}`);
	}
});

void test("a superseded PR cancels its native gate while live failures still get a verdict", async () => {
	const fixture = asRecord(
		JSON.parse(await readFile("scripts/fixtures/ci-superseded-pr.json", "utf8")),
		"superseded PR",
	);
	assert.equal(fixture.conclusion, "cancelled");
	const observed = asRecord(fixture.needs, "recorded prerequisite results");
	const recordedNeeds = {
		...Object.fromEntries(
			Object.entries(observed).map(([name, value]) => [
				name,
				{ result: asString(asRecord(value, name).result, `${name} result`) },
			]),
		),
		// The feedback eval gate is newer than this recording. Its path filter selects no change of that
		// run, so the job would have been skipped; the recording itself stays as it was captured.
		"feedback-eval": { result: "skipped" },
		// The server image startup check is newer too, and a pull request never runs it.
		"Server-image": { result: "skipped" },
		// The release checks on the change are newer too. Their path filters select no change of that
		// run, so both would have been skipped.
		"Chart-upgrade": { result: "skipped" },
		"Sandbox-qualification": { result: "skipped" },
		// The recorded `Docker` job built the images as well.
		"Image-build": {
			result: asString(asRecord(observed.Docker, "Docker").result, "Docker result"),
		},
	};
	assert.equal(
		"feedback-eval" in observed,
		false,
		"the recording now holds the gate: drop this model",
	);
	const recordedJobs = asArray(fixture.jobs, "recorded jobs").map((entry) =>
		asRecord(entry, "recorded job"),
	);
	assert.equal(
		recordedJobs.find((entry) => entry.name === "CI Status Gate")?.conclusion,
		"failure",
	);
	assert.equal(
		recordedJobs.filter((entry) =>
			asArray(entry.steps, "recorded steps").some((entryStep) => {
				const result = asRecord(entryStep, "recorded step");
				return result.name === "Upload test results" && result.conclusion === "failure";
			}),
		).length,
		2,
	);
	const witness = asRecord(fixture.cancellation_witness, "hosted cancellation witness");
	assert.equal(witness.name, "Report unsuccessful merge group");
	assert.equal(witness.conclusion, "cancelled");
	const workflow = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
	assert.equal(
		jobRuns(
			workflow,
			"report-unsuccessful-merge-group",
			"pull_request",
			{
				"all-ci-passed": { result: "failure", outputs: { verdict: "cancelled" } },
			},
			true,
		),
		false,
	);
	assert.equal(
		jobRuns(
			workflow,
			"all-ci-passed",
			asString(fixture.event, "recorded event"),
			recordedNeeds,
			true,
		),
		false,
	);
	const green = Object.fromEntries(
		needsOf(workflow, "all-ci-passed").map((name) => [name, { result: "success" }]),
	);
	for (const event of ["pull_request", "merge_group", "push", "workflow_dispatch"]) {
		for (const result of ["success", "failure", "cancelled", "skipped"]) {
			const needs = { ...green, Test: { result } };
			assert.equal(
				jobRuns(workflow, "all-ci-passed", event, needs, false),
				true,
				`${event}, ${result}: live run must evaluate`,
			);
			assert.equal(
				jobRuns(workflow, "all-ci-passed", event, needs, true),
				event === "merge_group",
				`${event}, ${result}: only merge groups evaluate after cancellation`,
			);
		}
	}
});

void test(
	"a cancelled caller cannot hide a native failed leaf or reuse an earlier attempt's verdict",
	runnerStepsOnly,
	async () => {
		const workflow = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
		const gate = ["jobs", "all-ci-passed"];
		assert.equal(
			workflow.getIn([...gate, "if"]),
			`\${{ !cancelled() || github.event_name == 'merge_group' }}`,
		);
		assert.equal(workflow.getIn([...gate, "permissions", "actions"]), "read");
		const needs = {
			Build: { result: "cancelled" },
			"detect-changes": { result: "success", outputs: {} },
		};
		const shell = expandExpressions(runScript(workflow, gate, "Evaluate CI results"), {
			needs,
			github: { event_name: "merge_group" },
			inputs: {},
		});
		for (const [counts, status, verdict] of [
			["0\n1", "0", "failure"],
			["0\n0", "0", "cancelled"],
			["", "1", "failure"],
		]) {
			const run = await runStep(
				`gh() { [ "$*" = "$EXPECTED" ] || return 1; printf '%s\\n' "$COUNTS"; return "$API_STATUS"; }\n${shell}`,
				{
					NEEDS: JSON.stringify(needs),
					MERGE_GROUP: "true",
					RUN_ID: "123",
					RUN_ATTEMPT: "2",
					GITHUB_REPOSITORY: "owner/repo",
					EXPECTED:
						'api --paginate repos/owner/repo/actions/runs/123/attempts/2/jobs?per_page=100 --jq [.jobs[] | select(.conclusion == "failure")] | length',
					COUNTS: counts ?? "",
					API_STATUS: status ?? "1",
				},
			);
			assert.equal(run.failed, true, run.diagnosis);
			assert.equal(run.outputs.status, verdict, run.diagnosis);
		}
	},
);

void test("only the fail-fast jobs, and the listed exceptions, can write to Actions", async () => {
	const grants: string[] = [];
	const sources = await workflowSources();
	const callsCancel = (file: string): boolean => {
		if (file === CANCEL_WORKFLOW) {
			return true;
		}
		const workflow = asRecord(parseDocument(sources.get(file) ?? "").toJSON(), file);
		return Object.values(asRecord(workflow.jobs, "jobs")).some((value) => {
			const workerDefinition = asRecord(value, "job");
			if (isCancelWorker(workerDefinition)) {
				return true;
			}
			const { uses } = workerDefinition;
			return (
				typeof uses === "string" &&
				uses.startsWith("./.github/workflows/") &&
				callsCancel(uses.slice(2))
			);
		});
	};
	for (const [file, source] of sources) {
		const workflow = asRecord(parseDocument(source).toJSON(), file);
		assert.equal(writesActions(workflow.permissions), false, `${file} grants it to every job`);
		if (file === CANCEL_WORKFLOW) {
			continue;
		}
		for (const [name, definition] of Object.entries(asRecord(workflow.jobs, `${file} jobs`))) {
			const worker = asRecord(definition, name);
			if (typeof worker.uses === "string") {
				const forwardsCancel =
					worker.uses.startsWith("./.github/workflows/") && callsCancel(worker.uses.slice(2));
				assert.equal(
					writesActions(worker.permissions),
					forwardsCancel,
					`${file}#${name}: helper permission must pass through every caller`,
				);
			} else if (writesActions(worker.permissions) && !isCancelWorker(worker)) {
				grants.push(`${file}#${name}`);
			}
		}
	}

	assert.deepEqual(grants.toSorted(), Object.keys(ACTIONS_WRITE_GRANTS).toSorted());
});

void test("the CI outline has static names and one reusable level, including skipped workers", async () => {
	const root = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
	const jobs = asRecord(asRecord(root.toJSON(), "CI/CD").jobs, "jobs");
	assert.equal(asRecord(jobs["all-ci-passed"], "gate").name, "CI Status Gate");
	assert.equal(jobs["start-ci"], undefined, "the status-only admission design was rejected");
	const gateScript = runScript(root, ["jobs", "all-ci-passed"], "Evaluate CI results");
	const labels = /jq -r '(?<labels>\{[\s\S]*?\}) as \$names/u.exec(gateScript)?.groups?.labels;
	assert.ok(isSet(labels), "the summary names every native result with its sidebar name");
	const names = asRecord(JSON.parse(labels), "summary names");
	assert.deepEqual(Object.keys(names).toSorted(), needsOf(root, "all-ci-passed").toSorted());
	for (const [key, label] of Object.entries(names)) {
		assert.equal(label, asRecord(jobs[key], key).name ?? key, key);
	}
	const suites = parseDocument(await readFile(".github/workflows/ci-tests.yml", "utf8"));
	assert.equal(suites.getIn(["env", "INTEGRATION_COUNT"]), String(committedShards()));
	for (let index = 1; index <= committedShards(); index += 1) {
		assert.equal(
			suites.getIn(["jobs", `server-integration-${index}`, "name"]),
			`Integration (${index} of ${committedShards()})`,
		);
	}
	const build = parseDocument(await readFile(".github/workflows/ci-build.yml", "utf8"));
	assert.deepEqual(
		databaseWorkers.map((name) => `Build / ${String(build.getIn(["jobs", name, "name"]))}`),
		databaseJobs(),
	);
	// Two jobs with the same part would leave the classes of another part without a run.
	for (const [index, name] of databaseWorkers.entries()) {
		assert.equal(build.getIn(["jobs", name, "env", "DATABASE_SHARD"]), String(index + 1));
		assert.equal(build.hasIn(["jobs", name, "continue-on-error"]), false);
		const tests = namedStep(build, ["jobs", name], "Run database contract tests");
		assert.equal(tests.has("continue-on-error"), false);
		assert.equal(tests.getIn(["env", "HEPHAESTUS_DATABASE_SHARD"]), `\${{ env.DATABASE_SHARD }}`);
	}
	for (const [key, definition] of Object.entries(jobs)) {
		const caller = asRecord(definition, key);
		const name = asString(caller.name ?? key, "caller name");
		assert.doesNotMatch(name, /\$\{\{| \/ /u, key);
		if (typeof caller.uses !== "string") {
			continue;
		}
		assert.equal(caller.strategy, undefined, `${key}: a caller matrix repeats its stage`);
		const callee = asRecord(
			parseDocument(await readFile(caller.uses.slice(2), "utf8")).toJSON(),
			key,
		);
		for (const [workerKey, value] of Object.entries(asRecord(callee.jobs, key))) {
			const worker = asRecord(value, workerKey);
			assert.equal(
				worker.uses,
				undefined,
				`${key}/${workerKey}: a nested workflow adds a sidebar level`,
			);
			const label = asString(worker.name ?? workerKey, "worker name");
			assert.doesNotMatch(label, /\$\{\{|^(?:Gates|Build|Run)$/u, `${key}/${workerKey}`);
			assert.notEqual(label, name, `${key}/${workerKey}: the child repeats its stage`);
		}
	}
});

void test("the feedback eval gate runs on its paths in every tier, a stacked layer's light tier included", async () => {
	const workflow = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
	const runs = (outputs: Record<string, string>, event = "pull_request") =>
		jobRuns(workflow, "feedback-eval", event, {
			"detect-changes": {
				result: "success",
				outputs: {
					should_skip: "false",
					"version-bump": "false",
					unfiltered: "false",
					"light-tier": "false",
					"feedback-eval": "false",
					...outputs,
				},
			},
		});
	assert.equal(runs({ "feedback-eval": "true", "light-tier": "true" }), true);
	assert.equal(runs({ "feedback-eval": "true" }), true);
	assert.equal(runs({ "feedback-eval": "true" }, "merge_group"), true);
	assert.equal(runs({ "light-tier": "true" }), false);
	assert.equal(runs({}), false);
});

/** The `github` context of a feedback eval panel run: its event, the action and label, and the head's repository. */
function panelContext(
	event: string,
	action: string,
	label?: string,
	headRepository = "hephaestus/hephaestus",
) {
	return {
		github: {
			event_name: event,
			repository: "hephaestus/hephaestus",
			event: {
				action,
				...(label === undefined ? {} : { label: { name: label } }),
				pull_request: { number: 7, head: { repo: { full_name: headRepository } } },
			},
		},
		vars: {},
	};
}

void test("only a person starts the feedback eval panel: a manual run or the eval:run label, never a path or a schedule", async () => {
	const workflow = parseDocument(
		await readFile(".github/workflows/feedback-eval-panel.yml", "utf8"),
	);
	const triggers = asRecord(asRecord(workflow.toJS(), "panel workflow").on, "panel triggers");
	// No schedule and no path filter: a change to the composer starts nothing by itself.
	assert.deepEqual(Object.keys(triggers).toSorted(), ["pull_request", "workflow_dispatch"]);
	assert.deepEqual(asRecord(triggers.pull_request, "pull_request trigger"), { types: ["labeled"] });
	const starts = (event: string, action: string, label?: string, headRepository?: string) =>
		expandExpressions(
			`\${{ ${asString(workflow.getIn(["jobs", "provider", "if"]), "provider if")} }}`,
			panelContext(event, action, label, headRepository),
		) === "true";
	assert.equal(starts("workflow_dispatch", ""), true);
	assert.equal(starts("pull_request", "labeled", "eval:run"), true);
	// Another label starts nothing, and a fork gets no run: it has no secrets.
	assert.equal(starts("pull_request", "labeled", "ci:full"), false);
	assert.equal(starts("pull_request", "labeled", "eval:run", "someone/hephaestus"), false);
	// A person started the run, so it composes the whole panel.
	const compose = String(namedStep(workflow, ["jobs", "panel"], "Compose the panel").get("run"));
	assert.match(compose, /^node scripts\/feedback-eval-gate\.ts --model /u);
	// One composer at a time on the endpoint, panel or decision, and none cancels another; a run for an unrelated
	// label never enters the group.
	assert.equal(workflow.has("concurrency"), false);
	assert.equal(workflow.getIn(["jobs", "panel", "concurrency", "group"]), "ci-model-endpoint");
	assert.equal(workflow.getIn(["jobs", "panel", "concurrency", "cancel-in-progress"]), false);
	// The provider check and the panel only: a run reports in its job summary, to the person who started it.
	assert.deepEqual(
		Object.keys(asRecord(asRecord(workflow.toJS(), "panel workflow").jobs, "jobs")).toSorted(),
		["panel", "provider"],
	);
});

void test(
	"a retarget re-runs only the head it was told about, and only without a queue-tier run of that head",
	runnerStepsOnly,
	async () => {
		const retarget = parseDocument(await readFile(".github/workflows/retarget.yml", "utf8"));
		const shell = runScript(retarget, ["jobs", "rerun"], "Run the head's CI/CD run again");
		// Without it, the token cannot read the head, and every retarget fails.
		assert.equal(retarget.getIn(["jobs", "rerun", "permissions", "pull-requests"]), "read");
		const condition = asString(retarget.getIn(["jobs", "rerun", "if"]), "retarget condition");
		const from = { ref: { from: "feat/lower-layer" } };
		for (const [ref, head, changed, runs] of [
			["main", "owner/repo", { base: from }, "true"],
			["integration/practice-workflows", "owner/repo", { base: from }, "true"],
			["integration-notes", "owner/repo", { base: from }, "false"],
			["feat/layer", "owner/repo", { base: from }, "false"],
			["main", "fork/repo", { base: from }, "false"],
			["integration/practice-workflows", "fork/repo", { base: from }, "false"],
			["main", "owner/repo", {}, "false"],
			["integration/practice-workflows", "owner/repo", {}, "false"],
		] as const) {
			const github = {
				repository: "owner/repo",
				event: {
					repository: { default_branch: "main" },
					changes: changed,
					pull_request: { base: { ref }, head: { repo: { full_name: head } } },
				},
			};
			assert.equal(
				expandExpressions(`\${{ ${condition} }}`, { github }),
				runs,
				JSON.stringify([ref, head, changed]),
			);
		}
		const directory = await mkdtemp(path.join(tmpdir(), "retarget-"));
		const calls = path.join(directory, "calls");
		// `gh pr view` answers the event's head until `gh run watch` has run, then the pushed head.
		await writeFile(
			path.join(directory, "gh"),
			[
				"#!/bin/sh",
				`echo "gh $*" >> "${calls}"`,
				'case "$1 $2" in',
				'"pr view") [ -n "$STUB_PR_FAILS" ] && exit 1; [ -n "$STUB_PR_EMPTY" ] && exit 0',
				`  if [ -e "${directory}/pushed" ] || [ -n "$STUB_PUSHED_FIRST" ]; then echo new; else echo old; fi ;;`,
				'"run list") echo "$STUB_RUN" ;;',
				// The workflow's own filter reads the run, so a renamed step or job fails here.
				'"run view") [ -n "$STUB_VIEW_FAILS" ] && exit 1',
				'  while [ "$1" != --jq ]; do shift; done; printf %s "$STUB_JOBS" | jq -r "$2" ;;',
				`"run watch") [ -n "$STUB_PUSH_DURING_CANCEL" ] && touch "${directory}/pushed" ;;`,
				"esac",
				"exit 0",
				"",
			].join("\n"),
		);
		await chmod(path.join(directory, "gh"), 0o755);
		const environment = {
			GITHUB_REPOSITORY: "hephaestus-build/Hephaestus",
			HEAD_SHA: "old",
			PATH: `${directory}${path.delimiter}${process.env.PATH ?? ""}`,
			PR_NUMBER: "7",
		};
		const attempt = async (stub: Record<string, string>) => {
			await rm(calls, { force: true });
			await rm(path.join(directory, "pushed"), { force: true });
			const result = await runStep(shell, { ...environment, ...stub });
			return { ...result, calls: existsSync(calls) ? await readFile(calls, "utf8") : "" };
		};

		const unchanged = await attempt({ STUB_RUN: "101 completed" });
		assert.equal(unchanged.failed, false, unchanged.diagnosis);
		assert.match(unchanged.calls, /^gh pr view 7 --repo hephaestus-build\/Hephaestus /mu);
		assert.match(unchanged.calls, /^gh run rerun 101 /mu);

		// `Changes` is the job that the tier step belongs to in CI/CD.
		const cicd = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
		const changes = String(cicd.getIn(["jobs", "detect-changes", "name"]));
		namedStep(cicd, ["jobs", "detect-changes"], QUEUE_TIER_STEP);
		const jobs = (conclusion: string) =>
			JSON.stringify({
				jobs: [
					{ name: "Quality", steps: [{ name: "Set up job", conclusion: "success" }] },
					{ name: changes, steps: [{ name: QUEUE_TIER_STEP, conclusion }] },
				],
			});
		// A run that verifies the queue tier is there already, or goes on: nothing starts and nothing stops.
		for (const run of ["completed success", "completed failure", "in_progress ", "queued "]) {
			const full = await attempt({ STUB_RUN: `101 ${run}`, STUB_JOBS: jobs("success") });
			assert.equal(full.failed, false, full.diagnosis);
			assert.match(full.calls, /^gh run view 101 /mu);
			assert.doesNotMatch(full.calls, /^gh run (?:cancel|rerun) /mu, run);
		}
		// A light run, a cancelled one, one that has not read its tier and an unreadable one are run again.
		const runAgain: Record<string, string>[] = [
			{ STUB_RUN: "101 completed success", STUB_JOBS: jobs("skipped") },
			{ STUB_RUN: "101 completed cancelled", STUB_JOBS: jobs("success") },
			{ STUB_RUN: "101 queued ", STUB_JOBS: '{"jobs":[]}' },
			{ STUB_RUN: "101 completed success", STUB_JOBS: jobs("success"), STUB_VIEW_FAILS: "1" },
		];
		for (const stub of runAgain) {
			const again = await attempt(stub);
			assert.equal(again.failed, false, again.diagnosis);
			assert.match(again.calls, /^gh run rerun 101 /mu, JSON.stringify(stub));
		}

		const pushedFirst = await attempt({ STUB_RUN: "101 completed", STUB_PUSHED_FIRST: "1" });
		assert.equal(pushedFirst.failed, false, pushedFirst.diagnosis);
		assert.doesNotMatch(pushedFirst.calls, /^gh run (?:list|cancel|rerun) /mu);

		// The old head's run is still going, and the push lands while the job waits for its cancel.
		const pushedDuringCancel = await attempt({
			STUB_RUN: "101 in_progress",
			STUB_PUSH_DURING_CANCEL: "1",
		});
		assert.equal(pushedDuringCancel.failed, false, pushedDuringCancel.diagnosis);
		assert.match(pushedDuringCancel.calls, /^gh run cancel 101 /mu);
		assert.doesNotMatch(pushedDuringCancel.calls, /^gh run rerun /mu);

		// An unreadable head fails the job instead of passing as a moved one.
		const unreadable = await attempt({ STUB_RUN: "101 completed", STUB_PR_FAILS: "1" });
		assert.equal(unreadable.failed, true);
		assert.doesNotMatch(unreadable.calls, /^gh run rerun /mu);
		const empty = await attempt({ STUB_RUN: "101 completed", STUB_PR_EMPTY: "1" });
		assert.equal(empty.failed, true);
		assert.doesNotMatch(empty.calls, /^gh run rerun /mu);
	},
);

void test("the web app's unit test shards cover the suite once, and one report merges them all", async () => {
	const workflow = asRecord(
		parseDocument(await readFile(".github/workflows/ci-quality-gates.yml", "utf8")).toJS(),
		"workflow",
	);
	const jobs = asRecord(workflow.jobs, "jobs");
	const shards = Object.entries(jobs)
		.map(([key, value]) => [key, asRecord(value, key).env] as const)
		.filter(([, env]) => isRecord(env) && env.QUALITY_LEG === "webapp-tests")
		.map(([key, env]) => [key, asRecord(env, `${key} env`)] as const);
	const total = shards.length;
	assert.ok(total >= 2, "the web app's unit tests run in shards");
	// Every index from 1 to the total, once, each with the same total: Vitest then runs each file once.
	assert.deepEqual(
		shards.map(([, env]) => String(env.NODE_TEST_SHARD)).toSorted((a, b) => a.localeCompare(b)),
		Array.from({ length: total }, (_, index) => `${String(index + 1)}/${String(total)}`),
	);
	// The tooling tests take Node's own sharding, and their jobs must cover each suite once too.
	const tooling = Object.values(jobs)
		.map((value) => asRecord(value, "job").env)
		.filter(isRecord)
		.filter((env) => env.QUALITY_LEG === "tooling" && env.NODE_TEST_SHARD !== "");
	assert.ok(tooling.length > 0, "a job runs the tooling tests");
	assert.deepEqual(
		tooling.map((env) => String(env.NODE_TEST_SHARD)).toSorted((a, b) => a.localeCompare(b)),
		tooling.map((_, index) => `${String(index + 1)}/${String(tooling.length)}`),
	);
	// The report needs every shard and runs after a failed one; the gate judges the reusable
	// workflow, so a failed shard or report fails `Quality` and CI Status Gate.
	const report = asRecord(jobs["webapp-test-report"], "webapp-test-report");
	assert.deepEqual(
		asStringArray(report.needs, "report needs").toSorted(),
		shards.map(([key]) => key).toSorted(),
	);
	assert.match(String(report.if), /!cancelled\(\)/u);
	assert.equal(asRecord(report.env, "report env").QUALITY_LEG, "webapp-report");
	// A re-run of failed jobs runs only the failed shards, so the report reads every attempt's
	// artifacts and merges each shard's newest blob, not only the current attempt's.
	const reportSteps = asArray(report.steps, "report steps").map((item) => asRecord(item, "step"));
	const at = (name: string) => reportSteps.findIndex((item) => item.name === name);
	const download = reportSteps[at("Download the web app's test shards")];
	assert.deepEqual(asRecord(download?.with, "download inputs"), {
		pattern: "webapp-tests-*-blob-*",
		path: `\${{ runner.temp }}/webapp-test-blobs`,
	});
	assert.equal(
		reportSteps[at("Select each shard's newest blob")]?.run,
		'node scripts/select-shard-blobs.ts "$RUNNER_TEMP/webapp-test-blobs" webapp/test-results/blobs',
	);
	assert.ok(at("Select each shard's newest blob") > at("Download the web app's test shards"));
	const tasks = await readFile("vite.config.ts", "utf8");
	// A shard drops the coverage floors, and the merged report applies them to the whole suite.
	assert.match(
		tasks,
		/"ci:webapp-tests": run\(\s*`vp -C webapp test --run --project app --coverage \$\{noCoverageFloors\}/u,
	);
	assert.match(tasks, /--reporter=blob/u);
	assert.match(
		tasks,
		/"vp -C webapp test --run --merge-reports=\.\/test-results\/blobs --coverage"/u,
	);
	const config = await readFile("webapp/vite.config.ts", "utf8");
	assert.match(
		config,
		/thresholds: \{ statements: \d+, branches: \d+, functions: \d+, lines: \d+ \}/u,
	);
});

void test("a merge group stacked behind another detects changes from where the group leaves main", async (context) => {
	const workflow = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
	const jobPath = ["jobs", "detect-changes"];
	const resolve = namedStep(workflow, jobPath, "Resolve where the merge group leaves main");
	assert.equal(resolve.get("id"), "group_base");
	assert.equal(resolve.get("if"), "github.event_name == 'merge_group'");
	assert.equal(resolve.getIn(["env", "BASE_REF"]), `\${{ github.event.merge_group.base_ref }}`);
	// The filter and the release-candidate check judge the same diff.
	assert.equal(
		step(workflow, jobPath, "dorny/paths-filter").get("base"),
		`\${{ steps.group_base.outputs.sha }}`,
	);
	assert.equal(
		namedStep(workflow, jobPath, "Detect the release candidate").getIn(["env", "MERGE_BASE_SHA"]),
		`\${{ steps.group_base.outputs.sha }}`,
	);
	const steps = workflow.getIn([...jobPath, "steps"]);
	assert.ok(isSeq(steps));
	const order = (name: string) =>
		steps.items.findIndex(
			(entry) => isMap(entry) && (entry.get("name") === name || entry.get("id") === name),
		);
	assert.ok(
		order("group_base") < order("release_candidate") && order("group_base") < order("filter"),
	);

	// #4477's group failed the browser suite; #4536's group behind it changed only CI files, judged
	// its own diff against #4477's group head, skipped the suite and passed, and the queue merged both.
	const root = await mkdtemp(path.join(tmpdir(), "merge-group-base-"));
	context.after(async () => rm(root, { recursive: true, force: true }));
	const env = environmentForGitFixture();
	const git = (cwd: string, ...args: string[]) => {
		const result = spawnSync("git", args, { cwd, env, encoding: "utf8" });
		assert.equal(result.status, 0, result.stderr);
		return result.stdout.trim();
	};
	const origin = path.join(root, "origin.git");
	const work = path.join(root, "work");
	git(root, "init", "-q", "--bare", "--initial-branch=main", origin);
	git(root, "clone", "-q", origin, work);
	const commit = async (file: string, message: string) => {
		await mkdir(path.dirname(path.join(work, file)), { recursive: true });
		await writeFile(path.join(work, file), `${message}\n`);
		git(work, "add", "--all");
		git(
			work,
			"-c",
			"user.name=Test",
			"-c",
			"user.email=test@example.com",
			"commit",
			"-qm",
			message,
		);
		return git(work, "rev-parse", "HEAD");
	};
	const main = await commit("README.md", "main");
	git(work, "push", "-q", "origin", "HEAD:refs/heads/main");
	const ahead = await commit("webapp/src/tour.tsx", "the group ahead changes the web app");
	const group = await commit(
		".github/workflows/ci-quality-gates.yml",
		"this group changes only CI",
	);
	git(work, "checkout", "-q", "--detach", group);
	const output = path.join(root, "output");
	await writeFile(output, "");
	const run = spawnSync("bash", ["--noprofile", "--norc", "-e", "-c", String(resolve.get("run"))], {
		cwd: work,
		encoding: "utf8",
		env: { ...env, BASE_REF: "refs/heads/main", GITHUB_OUTPUT: output },
	});
	assert.equal(run.status, 0, run.stderr);
	const base = /^sha=(?<sha>[0-9a-f]{40})$/mu.exec(await readFile(output, "utf8"))?.groups?.sha;
	assert.equal(base, main);
	// The event's base_sha, the group ahead, would have hidden the web app change.
	assert.deepEqual(git(work, "diff", "--name-only", ahead, group).split("\n"), [
		".github/workflows/ci-quality-gates.yml",
	]);
	assert.deepEqual(git(work, "diff", "--name-only", main, group).split("\n").toSorted(), [
		".github/workflows/ci-quality-gates.yml",
		"webapp/src/tour.tsx",
	]);
	// Once the group ahead has merged, main holds it, and this group's own change remains to judge.
	git(work, "push", "-q", "origin", `${ahead}:refs/heads/main`);
	const resolved = async (baseRef: string) => {
		await writeFile(output, "");
		const result = spawnSync(
			"bash",
			["--noprofile", "--norc", "-e", "-c", String(resolve.get("run"))],
			{
				cwd: work,
				encoding: "utf8",
				env: { ...env, BASE_REF: baseRef, GITHUB_OUTPUT: output },
			},
		);
		return { status: result.status, written: await readFile(output, "utf8") };
	};
	const merged = await resolved("refs/heads/main");
	assert.equal(merged.written.trim(), `sha=${ahead}`);
	// A base that cannot be resolved fails the run instead of judging a narrower diff.
	const missing = await resolved("refs/heads/no-such-branch");
	assert.notEqual(missing.status, 0);
	assert.equal(missing.written, "");

	// Every other check that measures a group from a base takes the same base.
	const source = asRecord(workflow.toJS(), "workflow");
	const jobs = asRecord(source.jobs, "jobs");
	assert.equal(
		asRecord(asRecord(jobs["detect-changes"], "detect-changes").outputs, "outputs")[
			"merge-group-base"
		],
		`\${{ steps.group_base.outputs.sha }}`,
	);
	for (const caller of ["Security", "Quality"]) {
		assert.equal(
			asRecord(asRecord(jobs[caller], caller).with, `${caller} inputs`).merge_group_base,
			`\${{ needs.detect-changes.outputs.merge-group-base }}`,
			caller,
		);
	}
	const scan = parseDocument(await readFile(".github/workflows/ci-security-scan.yml", "utf8"));
	const scanPath = ["jobs", "security-scan"];
	const ahead2 = namedStep(scan, scanPath, "Changelog immutability guard against the entry ahead");
	assert.match(String(ahead2.get("if")), /github\.event_name == 'merge_group'/u);
	assert.equal(ahead2.getIn(["env", "BASE"]), `\${{ github.event.merge_group.base_sha }}`);
	assert.match(
		String(namedStep(scan, scanPath, "Evaluate security and repository policy").get("run")),
		/"\$CHANGELOG_AHEAD"/u,
	);
	assert.match(
		await readFile(".github/workflows/ci-quality-gates.yml", "utf8"),
		/BUNDLE_BASE: \$\{\{ inputs\.merge_group_base \}\}/u,
	);
});

// A merge group's commit becomes a main commit, so a status that a run outside a pull request
// posts shows on main. Only the statuses that gate a merge belong there. A review signal, such as
// the Storybook preview, posts on the pull request alone.
const GATE_STATUSES = new Set(["All CI Passed", "Full integration"]);

void test("outside a pull request, a workflow posts only the commit statuses that gate a merge", async () => {
	const posters: string[] = [];
	const files = await readdir(".github/workflows");
	for (const file of files.filter((name) => /\.ya?ml$/u.test(name))) {
		const workflow: unknown = parse(await readFile(path.join(".github/workflows", file), "utf8"));
		const jobs = asRecord(asRecord(workflow, file).jobs ?? {}, `${file} jobs`);
		for (const [jobName, value] of Object.entries(jobs)) {
			const definition = asRecord(value, `${file} ${jobName}`);
			for (const raw of asArray(definition.steps ?? [], `${file} ${jobName} steps`)) {
				const entry = asRecord(raw, `${file} ${jobName} step`);
				const { script } = asRecord(entry.with ?? {}, `${file} ${jobName} with`);
				if (typeof script !== "string" || !script.includes("createCommitStatus")) {
					continue;
				}
				const contexts = [...script.matchAll(/context: '(?<name>[^']+)'/gu)].map(
					({ groups }) => groups?.name ?? "",
				);
				assert.ok(contexts.length > 0, `${file} ${jobName}: a commit status names its context`);
				const pullRequestOnly = [definition.if, entry.if].some(
					(condition) =>
						typeof condition === "string" &&
						/^(?:\$\{\{\s*)?github\.event_name == 'pull_request' &&/u.test(condition.trim()),
				);
				for (const context of contexts) {
					posters.push(context);
					assert.ok(
						GATE_STATUSES.has(context) || pullRequestOnly,
						`${file} ${jobName} posts "${context}" outside a pull request, where it would show on main`,
					);
				}
			}
		}
	}
	assert.deepEqual([...new Set(posters)].toSorted(), [
		"All CI Passed",
		"Full integration",
		"Preview / Storybook",
	]);
});
