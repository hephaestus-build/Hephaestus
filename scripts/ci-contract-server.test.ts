import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { readFile } from "node:fs/promises";
import { describe, test } from "node:test";
import { data, Evaluator, Lexer, Parser } from "@actions/expressions";
import { minimatch } from "minimatch";
import { isMap, isSeq, visit } from "yaml";
import { pathFilters } from "./check-affected.ts";
import {
	type Completion,
	escapeRegExp,
	evaluateTierOutput,
	expandExpressions,
	integrationShards,
	job,
	jobRuns,
	matrixValues,
	namedStep,
	needsOf,
	parseDocument,
	pathFilter,
	pullRequestPaths,
	runScript,
	SERVER_TIERS,
	serverShards,
	step,
	stepInputs,
	workflowSources,
	databaseWorkers,
} from "./ci-contract-support.ts";
import { isSet } from "./lib/env.ts";
import { environmentWithoutGitRepository } from "./lib/git-environment.ts";
import { asArray, asRecord, asString } from "./lib/json.ts";

/** A settings file's pluginManagement block without comments. */
const pluginRepositories = async (file: string) => {
	const block = /pluginManagement \{[\s\S]*?\n\}/u.exec(await readFile(file, "utf8"))?.[0];
	assert.ok(block !== undefined, `${file} declares pluginManagement`);
	return block.replaceAll(/\s*\/\/.*$/gmu, "");
};

void test("the integration courses run on server changes in every pull request tier", async () => {
	const tests = parseDocument(await readFile(".github/workflows/ci-tests.yml", "utf8"));
	const filters = pathFilters(await readFile(".github/workflows/cicd.yml", "utf8"));
	for (const course of ["github", "gitlab", "slack", "outline", "figma"]) {
		const file = `scripts/${course}-course.ts`;
		assert.ok(filters.server?.some((pattern) => minimatch(file, pattern)) === true, file);
	}
	const courseJob = "server-courses";
	const command = namedStep(tests, ["jobs", courseJob], "Verify the integration courses");
	assert.equal(command.get("run"), "vp run test:server:courses");
	assert.equal(command.getIn(["env", "HEPHAESTUS_TEST_POSTGRES_IMAGE"]), "hephaestus-postgres:ci");
	for (const [server, skip, draft, light, migration, expected] of [
		[true, false, false, false, false, true],
		[true, false, true, false, true, true],
		[true, false, false, true, false, true],
		[false, false, false, false, false, false],
		[true, true, false, false, false, false],
	] as const) {
		assert.equal(
			jobRuns(tests, courseJob, "pull_request", {}, false, {
				application_server_changed: String(server),
				should_skip: String(skip),
				draft_tier: String(draft),
				light_tier: String(light),
				migration_only: String(migration),
			}),
			expected,
		);
	}
});

void test("the review shard checks the packaged server against the workflow runtime", async () => {
	const tests = parseDocument(await readFile(".github/workflows/ci-tests.yml", "utf8"));
	const command = namedStep(
		tests,
		["jobs", "server-integration"],
		"Verify workflow result admission",
	);
	assert.equal(command.get("if"), "env.INTEGRATION_SHARD == 'review'");
	assert.equal(command.get("run"), "node --test runtime/test/review.ts");
	assert.equal(command.getIn(["env", "HEPHAESTUS_TEST_POSTGRES_IMAGE"]), "hephaestus-postgres:ci");
	assert.equal(command.getIn(["env", "TESTCONTAINERS_RYUK_DISABLED"]), "true");
	assert.equal(command.hasIn(["env", "HEPHAESTUS_INTEGRATION_SHARD"]), false);

	const state = namedStep(
		tests,
		["jobs", "server-integration"],
		"Verify runtime state in a bucket",
	);
	// A failed worker check must not hide the result of this check. Any other failure still stops it.
	assert.equal(command.get("id"), "admission");
	assert.equal(
		state.get("if"),
		`\${{ !cancelled() && env.INTEGRATION_SHARD == 'review' && (success() || steps.admission.outcome == 'failure') }}`,
	);
	assert.equal(state.get("run"), "node --test runtime/test/state.ts");
	const image = /"(?<image>bitnamilegacy\/minio:[^"]+)"/u.exec(
		await readFile("runtime/test/state.ts", "utf8"),
	)?.groups?.image;
	const loaded = step(tests, ["jobs", "server-integration"], "./.github/actions/pinned-images").get(
		"images",
	);
	assert.ok(image !== undefined && String(loaded).split("\n").includes(image));
});

void test("Android checks shared build inputs and only iOS paths start the simulator", async () => {
	const caller = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
	const quality = parseDocument(await readFile(".github/workflows/ci-quality-gates.yml", "utf8"));
	for (const event of ["pull_request", "merge_group"]) {
		for (const [changed, runAndroid, runIos] of [
			["ios", false, true],
			["android", true, false],
			["quality-config", true, false],
			["unfiltered", true, false],
			["neither", false, false],
		] as const) {
			const outputs = {
				ios: String(changed === "ios"),
				android: String(changed === "android"),
				"quality-config": String(changed === "quality-config"),
				unfiltered: String(changed === "unfiltered"),
				should_skip: "false",
			};
			const needs = {
				"detect-changes": { result: "success", outputs },
				Security: { result: "skipped" },
			} as const;
			assert.equal(jobRuns(caller, "Quality", event, needs), changed !== "neither");
			const input = (name: string) =>
				expandExpressions(caller.getIn(["jobs", "Quality", "with", name]), { needs });
			const inputs = {
				ios_changed: input("ios_changed"),
				android_changed: input("android_changed"),
				should_skip: "false",
			};
			for (const name of ["ios", "swift-format", "android"]) {
				assert.equal(
					jobRuns(quality, name, event, {}, false, inputs),
					name === "android" ? runAndroid : runIos,
					`${event} ${changed} → ${name}`,
				);
			}
		}
	}
});

void describe("ci-contract: server", () => {
	void test("server CI uses native Gradle caching and verifies JUnit selection", async () => {
		const action = await readFile(".github/actions/setup-caches/action.yml", "utf8");
		assert.match(action, /gradle\/actions\/setup-gradle@/u);
		assert.doesNotMatch(action, /cache-type|\.m2/u);
		const workflow = parseDocument(await readFile(".github/workflows/ci-tests.yml", "utf8"));
		const caller = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
		assert.deepEqual(
			serverShards(caller, true).filter((shard) => !SERVER_TIERS.has(shard)),
			integrationShards(),
		);
		assert.equal(
			runScript(
				workflow,
				["jobs", "server-verification"],
				"Verify test tier and shard discovery, and run the architecture tests",
			),
			"vp run test:server:selection :application:architectureTest --max-workers=4",
		);
	});

	void test("a ready pull request runs its affected integration classes, and the database tests for a changed repository", async () => {
		const caller = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
		const tests = parseDocument(await readFile(".github/workflows/ci-tests.yml", "utf8"));
		assert.equal(
			caller.getIn(["jobs", "Test", "with", "affected_integration"]),
			`\${{ needs.detect-changes.outputs.affected-integration }}`,
		);
		assert.equal(
			runScript(caller, ["jobs", "detect-changes"], "Select the affected integration classes"),
			'node scripts/affected-integration-tests.ts --from "$EVENT_BASE"',
		);
		const ready = {
			should_skip: "false",
			application_server_changed: "true",
			full_integration: "false",
			migration_only: "false",
			affected_integration:
				"de.tum.cit.aet.hephaestus.reviews.review.ReviewCommandSettlementIntegrationTest",
		};
		const affected = (inputs: Record<string, string>) =>
			jobRuns(tests, "server-integration-affected", "pull_request", {}, false, {
				...ready,
				...inputs,
			});
		assert.equal(affected({}), true, "a ready pull request with affected classes runs them");
		assert.equal(affected({ affected_integration: "" }), false, "no affected class runs no job");
		assert.equal(
			affected({ full_integration: "true" }),
			false,
			"the numbered shards hold every class already",
		);
		assert.equal(affected({ draft_tier: "true" }), false, "a draft leaves them to its ready run");
		assert.equal(
			affected({ light_tier: "true" }),
			false,
			"a stack layer leaves them to its merge group",
		);
		assert.equal(
			tests.getIn(["jobs", "server-integration-affected", "env", "INTEGRATION_SHARD"]),
			"affected",
		);
		const databaseTier = (outputs: Record<string, string>) =>
			expandExpressions(caller.getIn(["jobs", "Build", "with", "database_tier"]), {
				needs: {
					"detect-changes": {
						outputs: {
							"rename-only": "false",
							"server-tests": "true",
							"full-integration": "false",
							...outputs,
						},
					},
				},
			});
		assert.equal(
			databaseTier({ "repository-changed": "true" }),
			"true",
			"a changed repository runs the database tests",
		);
		assert.equal(databaseTier({ "repository-changed": "false" }), "false");
		assert.equal(
			databaseTier({ "repository-changed": "true", "rename-only": "true" }),
			"false",
			"a rename-only head leaves them to the merge group",
		);
	});

	void test("weekly server profiles run CI's integration shards, never the whole tier", async () => {
		const ci = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
		const shards = serverShards(ci, true).filter((shard) => !SERVER_TIERS.has(shard));
		for (const [file, name, selectorAt] of [
			[".github/workflows/ci-profile.yml", "server-integration", undefined],
			[
				".github/workflows/ci-server-clean-reference.yml",
				"integration",
				"Profile integration execution",
			],
		] as const) {
			const workflow = parseDocument(await readFile(file, "utf8"));
			const jobPath = ["jobs", name];
			const matrix = workflow.getIn([...jobPath, "strategy", "matrix"]);
			assert.ok(isMap(matrix), `${file} profiles each shard`);
			assert.deepEqual(matrixValues(matrix, "shard"), shards, `${file} profiles CI's shards`);
			const environment =
				selectorAt === undefined
					? workflow.getIn([...jobPath, "env"])
					: namedStep(workflow, jobPath, selectorAt).get("env");
			assert.ok(isMap(environment), `${file} sets the shard selector`);
			assert.match(
				String(environment.get("HEPHAESTUS_INTEGRATION_SHARD")),
				/^\$\{\{ matrix\.shard \}\}$/u,
				`${file} selects the shard through the environment`,
			);
			assert.equal(matrix.has("exclude"), false, `${file} skips no shard`);
			const condition = workflow.getIn([...jobPath, "if"]);
			assert.ok(condition === undefined || typeof condition === "string");
			assert.doesNotMatch(condition ?? "", /matrix\./u, `${file} skips no shard`);
			assert.equal(
				workflow.getIn([...jobPath, "strategy", "fail-fast"]),
				false,
				`${file} profiles every shard when one fails`,
			);
			// One heavy runner at a time keeps weekly diagnostics cheap.
			assert.equal(
				workflow.getIn([...jobPath, "strategy", "max-parallel"]),
				1,
				`${file} profiles one shard at a time`,
			);
		}
		const profile = parseDocument(await readFile(".github/workflows/ci-profile.yml", "utf8"));
		assert.match(
			String(profile.getIn(["jobs", "server-integration", "env", "HISTORY_ARTIFACT"])),
			/\$\{\{ matrix\.shard \}\}/u,
			"each shard keeps its own history artifact",
		);
		const reference = parseDocument(
			await readFile(".github/workflows/ci-server-clean-reference.yml", "utf8"),
		);
		assert.equal(reference.getIn(["jobs", "integration", "needs"]), "verify");
		assert.match(
			String(reference.getIn(["jobs", "integration", "if"])),
			/^\$\{\{ !cancelled\(\) \}\}$/u,
			"shards start after the cold phase job, even when it fails",
		);
	});

	void test("migration PRs select database checks without promoting every shard", async () => {
		const caller = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
		const build = parseDocument(await readFile(".github/workflows/ci-build.yml", "utf8"));
		const filters = pathFilters(await readFile(".github/workflows/cicd.yml", "utf8"));
		const migrate = "server/application/src/main/resources/db/changelog/next/migration.xml";
		const source = "server/application/src/main/java/Application.java";
		// files, event, ci:full, release candidate, migration-only, queue tier, database checks
		for (const [files, event, full, candidate, only, queue, database] of [
			[[source], "pull_request", "false", "false", false, false, false],
			[[migrate, ".changeset/migration.md"], "pull_request", "false", "false", true, false, true],
			[
				[migrate, ".migration/schema.md", "docs/contributor/erd/schema.mmd"],
				"pull_request",
				"false",
				"false",
				true,
				false,
				true,
			],
			[[migrate, source], "pull_request", "false", "false", false, false, true],
			[[migrate, ".changeset/config.json"], "pull_request", "false", "false", false, false, true],
			[[".github/workflows/cicd.yml"], "pull_request", "false", "false", false, false, false],
			// It selects the server suites through test-config, without a contract change.
			[[".github/workflows/ci-tests.yml"], "pull_request", "false", "false", false, false, false],
			// What the drills read selects them on a pull request, without a migration change.
			[["docker/postgres/Dockerfile"], "pull_request", "false", "false", false, false, false],
			[
				["deploy/postgresql/pgbackrest.conf"],
				"pull_request",
				"false",
				"false",
				false,
				false,
				false,
			],
			[
				["deploy/chart/hephaestus/files/restore-clone-lockdown.sql"],
				"pull_request",
				"false",
				"false",
				false,
				false,
				false,
			],
			[["scripts/lib/restore-probe.ts"], "pull_request", "false", "false", false, false, false],
			[
				["deploy/chart/hephaestus/files/database-roles.sql"],
				"pull_request",
				"false",
				"false",
				false,
				false,
				false,
			],
			// A chart template does not reach the drills; the cluster legs test it.
			[
				["deploy/chart/hephaestus/templates/postgresql.yaml"],
				"pull_request",
				"false",
				"false",
				false,
				false,
				false,
			],
			[["webapp/e2e/review.spec.ts"], "pull_request", "false", "false", false, false, false],
			[[migrate], "pull_request", "true", "false", false, true, true],
			[[migrate], "pull_request", undefined, "false", false, true, true],
			[[migrate], "pull_request", "false", "true", false, false, true],
			[[migrate], "merge_group", "false", "false", false, true, true],
			[[source], "merge_group", "false", "false", false, true, true],
			[[migrate], "workflow_dispatch", "false", "false", false, true, true],
			[[migrate], "push", "false", "false", false, true, false],
		] as const) {
			const label = JSON.stringify({ files, event, full, candidate });
			const selected = Object.fromEntries(
				Object.entries(filters).map(([key, patterns]) => {
					const matches = files.some(
						(file) =>
							patterns
								.filter((pattern) => !pattern.startsWith("!"))
								.some((pattern) => minimatch(file, pattern, { dot: true })) &&
							patterns
								.filter((pattern) => pattern.startsWith("!"))
								.every((pattern) => !minimatch(file, pattern.slice(1), { dot: true })),
					);
					return [key, String(matches)];
				}),
			);
			const run = {
				full,
				releaseCandidate: candidate,
				filter: selected,
				pullRequest: { head: { repo: { full_name: "owner/repo" } } },
			};
			const output = (name: string) =>
				evaluateTierOutput(
					String(caller.getIn(["jobs", "detect-changes", "outputs", name])),
					event,
					run,
				);
			assert.equal(output("queue-tier"), String(queue), label);
			assert.equal(output("migration-only"), String(only), label);
			assert.equal(
				caller.getIn(["jobs", "Test", "with", "migration_only"]),
				`\${{ needs.detect-changes.outputs.migration-only }}`,
			);
			assert.equal(
				caller.getIn(["jobs", "Build", "with", "migrations_changed"]),
				`\${{ needs.detect-changes.outputs.light-tier != 'true' && needs.detect-changes.outputs.rename-only != 'true' && needs.detect-changes.outputs.draft-tier != 'true' && needs.detect-changes.outputs.migrations-changed == 'true' && 'true' || 'false' }}`,
			);
			const server = output("server-tests") === "true";
			// A same-repository pull request leaves the numbered shards and the database tests to its merge
			// group, unless it carries `ci:full`, its read failed or it is a release candidate.
			const shards = event !== "pull_request" || full !== "false" || candidate === "true";
			assert.equal(output("full-integration"), String(shards), label);
			assert.deepEqual(
				server ? serverShards(caller, shards, only) : [],
				server
					? [...(only ? [] : SERVER_TIERS), ...(shards ? integrationShards() : ["review"])]
					: [],
				label,
			);
			const contracts = expandExpressions(
				caller.getIn(["jobs", "Build", "with", "contracts_changed"]),
				{
					github: { event_name: event },
					needs: {
						"detect-changes": {
							outputs: { ...selected, unfiltered: output("unfiltered"), "version-bump": "false" },
						},
					},
				},
			);
			// The database tests follow the shards or the migrations; the drills follow the migrations.
			const databaseTier = expandExpressions(
				caller.getIn(["jobs", "Build", "with", "database_tier"]),
				{
					needs: {
						"detect-changes": {
							outputs: {
								"rename-only": "false",
								"server-tests": output("server-tests"),
								"full-integration": output("full-integration"),
							},
						},
					},
				},
			);
			const drillInputs = expandExpressions(
				caller.getIn(["jobs", "Build", "with", "drill_inputs_changed"]),
				{
					github: { event_name: event, event: { pull_request: { draft: false } } },
					needs: {
						"detect-changes": {
							outputs: { "rename-only": "false", "postgres-drill": selected["postgres-drill"] },
						},
					},
				},
			);
			const readsDrillInputs = event === "pull_request" && selected["postgres-drill"] === "true";
			for (const name of [...databaseWorkers, "postgres-drill"]) {
				assert.equal(
					jobRuns(build, name, event, {}, false, {
						contracts_changed: contracts,
						queue_tier: output("queue-tier"),
						migrations_changed: output("migrations-changed"),
						database_tier: databaseTier,
						drill_inputs_changed: drillInputs,
					}),
					// The contract checks gate both jobs; within them, a server change selects the database tests.
					contracts === "true" &&
						(databaseWorkers.includes(name)
							? database || (server && shards)
							: database || readsDrillInputs),
					`${name}: ${label}`,
				);
			}
			// The drills run only inside the Build caller, which needs the server package.
			if (readsDrillInputs) {
				const declared = caller.getIn(["jobs", "detect-changes", "outputs"]);
				assert.ok(isMap(declared));
				const outputs: Record<string, string> = {
					...selected,
					should_skip: "false",
					"queue-images-complete": "false",
				};
				for (const name of [
					"server-tests",
					"queue-tier",
					"light-tier",
					"head-images",
					"images",
					"any-code",
					"all-images",
					"unfiltered",
				]) {
					outputs[name] = evaluateTierOutput(String(declared.get(name)), event, run);
				}
				const results: Record<string, Completion> = {
					"detect-changes": { result: "success", outputs },
					Security: { result: "success" },
				};
				assert.ok(jobRuns(caller, "server-package", event, results), `server package: ${label}`);
				results["server-package"] = { result: "success" };
				// The drills read only the JAR, so they run also when no suite needs the test classes.
				results["server-test-classes"] = {
					result: jobRuns(caller, "server-test-classes", event, results) ? "success" : "skipped",
				};
				assert.ok(jobRuns(caller, "Build", event, results), `Build: ${label}`);
			}
			// A draft waits for its ready run, which runs the drills and the database tests.
			for (const input of ["drill_inputs_changed", "migrations_changed"]) {
				assert.equal(
					expandExpressions(caller.getIn(["jobs", "Build", "with", input]), {
						needs: {
							"detect-changes": {
								outputs: {
									"rename-only": "false",
									"draft-tier": "true",
									"postgres-drill": "true",
									"migrations-changed": "true",
								},
							},
						},
					}),
					"false",
					`a draft does not run the database tests or the drills for ${input}`,
				);
			}
			assert.equal(
				expandExpressions(caller.getIn(["jobs", "Build", "with", "database_tier"]), {
					needs: {
						"detect-changes": { outputs: { "rename-only": "true", "server-tests": "true" } },
					},
				}),
				"false",
				"a rename-only head leaves the database tests to the merge group",
			);
			assert.equal(
				expandExpressions(caller.getIn(["jobs", "Build", "with", "database_tier"]), {
					needs: {
						"detect-changes": {
							outputs: {
								"rename-only": "false",
								"server-tests": "true",
								"full-integration": "false",
							},
						},
					},
				}),
				"false",
				"a draft or a stack layer, which runs no shards, runs no database tier either",
			);
			assert.equal(
				expandExpressions(caller.getIn(["jobs", "Build", "with", "database_tier"]), {
					needs: {
						"detect-changes": {
							outputs: {
								"rename-only": "false",
								"server-tests": "false",
								"full-integration": "true",
							},
						},
					},
				}),
				"false",
				"a ready fork pull request that changes only the generated web client runs no database tests",
			);
			if (only) {
				assert.equal(
					jobRuns(build, "server-api", event, {}, false, {
						contracts_changed: contracts,
					}),
					true,
					"migration-only PRs keep generated schema and ERD drift proof",
				);
			}
		}
	});

	void test("migration caller conditions preserve fork checks, the draft tier and the stacked light tier", async () => {
		const caller = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
		const build = parseDocument(await readFile(".github/workflows/ci-build.yml", "utf8"));
		for (const [draft, light, fork] of [
			[false, "false", false],
			[true, "false", false],
			[false, "true", false],
			[true, "true", false],
			[false, "false", true],
			[true, "false", true],
			[false, undefined, false],
		] as const) {
			const run = {
				full: "false",
				images: "false",
				light,
				draft: String(draft),
				filter: { server: "true", migrations: "true", "non-migration": "false" },
				pullRequest: { draft, head: { repo: { full_name: fork ? "fork/repo" : "owner/repo" } } },
			};
			const declared = caller.getIn(["jobs", "detect-changes", "outputs"]);
			assert.ok(isMap(declared));
			const names = [
				"server-tests",
				"migration-only",
				"migrations-changed",
				"queue-tier",
				"light-tier",
				"draft",
				"draft-tier",
				"head-images",
				"images",
				"any-code",
				"all-images",
				"unfiltered",
				"publishable",
			];
			const outputs: Record<string, string> = {
				...run.filter,
				should_skip: "false",
				"queue-images-complete": "false",
			};
			for (const name of names) {
				outputs[name] = evaluateTierOutput(String(declared.get(name)), "pull_request", run);
			}
			const results: Record<string, Completion> = {
				"detect-changes": { result: "success", outputs },
				Security: { result: "success" },
			};
			const packaged = jobRuns(caller, "server-package", "pull_request", results);
			results["server-package"] = { result: packaged ? "success" : "skipped" };
			assert.ok(packaged, JSON.stringify(run));
			const compiled = jobRuns(caller, "server-test-classes", "pull_request", results);
			results["server-test-classes"] = { result: compiled ? "success" : "skipped" };
			assert.ok(compiled, JSON.stringify(run));
			assert.ok(jobRuns(caller, "Test", "pull_request", results), JSON.stringify(run));
			// A layer of a stack runs only Generated API of the build legs: ci-cd.mdx § Light tier for stacked layers.
			const built = jobRuns(caller, "Build", "pull_request", results);
			assert.ok(built, JSON.stringify(run));
			const inputs = Object.fromEntries(
				["contracts_changed", "queue_tier", "migrations_changed"].map((name) => [
					name,
					expandExpressions(caller.getIn(["jobs", "Build", "with", name]), {
						github: { event_name: "pull_request" },
						needs: results,
					}),
				]),
			);
			// A draft leaves the database tests and the drills to its ready run: ci-cd.mdx § Draft tier.
			for (const name of [...databaseWorkers, "postgres-drill"]) {
				assert.equal(
					jobRuns(build, name, "pull_request", {}, false, inputs),
					!draft && light !== "true",
					`${name}: ${JSON.stringify(run)}`,
				);
			}
			assert.equal(outputs.publishable, String(!fork));
		}
	});

	// The server build downloads in the background, so after a failed setup the download can still run.
	void test("the schema check waits for the whole server build, and runs after a failed check before it", async () => {
		const workflow = parseDocument(await readFile(".github/workflows/ci-build.yml", "utf8"));
		const steps = workflow.getIn(["jobs", "server-api", "steps"]);
		assert.ok(isSeq(steps));
		const entries = steps.items.map((item) => (isMap(item) ? item : undefined));
		const waits = (action: string) =>
			entries.findIndex(
				(item) =>
					item?.get("uses") === `./.github/actions/${action}` &&
					item.getIn(["with", "phase"]) === "wait",
			);
		const last = waits("postgres-image");
		assert.ok(waits("restore-server-build") >= 0 && waits("restore-server-build") < last);
		assert.equal(entries[last]?.get("id"), "postgres");
		const condition = String(
			namedStep(workflow, ["jobs", "server-api"], "Migration chain, schema drift and ERD").get(
				"if",
			),
		);
		const runs = (outcome: string) =>
			expandExpressions(condition.replace("!cancelled()", "true"), {
				steps: { postgres: { outcome }, openapi: { outcome: "failure" } },
			});
		assert.equal(runs("success"), "true");
		assert.equal(runs("skipped"), "false");
		assert.equal(runs("failure"), "false");
	});

	void test("one main-branch workflow is the only Gradle cache producer", async () => {
		const action = parseDocument(await readFile(".github/actions/setup-caches/action.yml", "utf8"));
		assert.equal(action.getIn(["inputs", "cache-write", "default"]), "false");
		assert.equal(
			namedStep(action, ["runs"], "Set up Gradle").getIn(["with", "cache-cleanup"]),
			"never",
			"raw verification metadata must survive the producer's save",
		);
		assert.equal(
			namedStep(action, ["runs"], "Set up JDK").getIn(["with", "java-version-file"]),
			".java-version",
		);
		const source = await readFile(".github/actions/setup-caches/action.yml", "utf8");
		assert.match(source, /inputs.cache-write != 'true' \|\| github.ref != format/u);
		// The Gradle action restores an older entry of the same job before a newer entry of another,
		// so a second writer, such as a package job that runs only when reuse fails, would pin stale state.
		const sources = await workflowSources();
		const writers = [...sources].filter(([, text]) => text.includes('cache-write: "true"'));
		assert.deepEqual(
			writers.map(([file]) => file),
			[".github/workflows/cache-gradle.yml"],
		);
		const producer = parseDocument(await readFile(".github/workflows/cache-gradle.yml", "utf8"));
		const branches = producer.getIn(["on", "push", "branches"]);
		assert.ok(isSeq(branches));
		assert.deepEqual(branches.toJSON(), ["main"]);
		const paths = producer.getIn(["on", "push", "paths"]);
		assert.ok(isSeq(paths));
		// Every Gradle input of the server, so a dependency or build change refreshes the cache.
		for (const file of [
			"server/build.gradle.kts",
			"server/application/build.gradle.kts",
			"server/application/gradle.lockfile",
			"server/generated-clients/gradle.lockfile",
			"server/settings-gradle.lockfile",
			"server/buildscript-gradle.lockfile",
			"server/gradle.properties",
			"server/gradle/libs.versions.toml",
			"server/gradle/wrapper/gradle-wrapper.properties",
			".java-version",
			"package.json",
			"pnpm-lock.yaml",
			"runtime/package.json",
			"runtime/src/reviews/workflows/catalog/workflows/default.ts",
			"runtime/src/reviews/workflows/graph/publish.ts",
			".github/actions/setup-toolchain/action.yml",
			".github/actions/setup-caches/action.yml",
			".github/workflows/cache-gradle.yml",
			"scripts/client-generators/kotlin/build.gradle.kts",
			"scripts/client-generators/kotlin/settings.gradle.kts",
			"scripts/client-generators/kotlin/gradle/verification-metadata.xml",
		]) {
			assert.ok(
				paths.items.some((pattern) => minimatch(file, String(pattern), { dot: true })),
				`${file} must refresh the Gradle cache`,
			);
		}
		// gate:client-generators builds the Kotlin client online from a temporary directory, so the
		// producer resolves that build's plugins and dependencies too.
		assert.match(
			runScript(
				producer,
				["jobs", "gradle"],
				"Resolve the Kotlin client's plugins and dependencies",
			),
			/--project-dir \.\.\/scripts\/client-generators\/kotlin resolveDependencies$/u,
		);
		assert.equal(
			await pluginRepositories("scripts/client-generators/kotlin/settings.gradle.kts"),
			await pluginRepositories("server/settings.gradle.kts"),
			"the Kotlin client resolves plugins from the server's repositories",
		);
		// Every server job downloads the whole build cache, so the producer saves the outputs of one build.
		const producerSteps = producer.getIn(["jobs", "gradle", "steps"]);
		assert.ok(isSeq(producerSteps));
		const names = producerSteps.items.map((item) => (isMap(item) ? String(item.get("name")) : ""));
		assert.equal(
			runScript(producer, ["jobs", "gradle"], "Drop the outputs of earlier builds"),
			"rm -rf ~/.gradle/caches/build-cache-1",
		);
		const drop = names.indexOf("Drop the outputs of earlier builds");
		const restore = producerSteps.items.findIndex(
			(item) => isMap(item) && item.get("uses") === "./.github/actions/setup-caches",
		);
		assert.ok(restore !== -1 && restore < drop, "The restore puts the earlier outputs back");
		assert.ok(drop < names.indexOf("Build what the server jobs restore"));
		// The producer runs what consumers resolve: packaging, test runtime and the server gates.
		const build = runScript(producer, ["jobs", "gradle"], "Build what the server jobs restore");
		for (const task of [
			"resolveDependencies",
			":application:bootJar",
			":application:testClasses",
			":application:testInventory",
			":application:pmdMain",
			":application:pmdTest",
			":application:spotlessCheck",
		]) {
			assert.ok(build.split(/\s+/u).includes(task), `the producer must run ${task}`);
		}
		const orchestrator = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
		const steps = orchestrator.getIn(["jobs", "server-package", "steps"]);
		assert.ok(isSeq(steps));
		const cache = steps.items.find(
			(item) => isMap(item) && item.get("uses") === "./.github/actions/setup-caches",
		);
		assert.ok(isMap(cache));
		assert.equal(cache.getIn(["with", "cache-write"]), undefined);
	});

	void test("runtime-only E2E sets up Java without Gradle", async () => {
		const browserSource = await readFile(".github/workflows/ci-browser-tests.yml", "utf8");
		const build =
			(await readFile(".github/workflows/ci-build.yml", "utf8")) +
			browserSource.split("jobs:\n")[1];
		for (const name of ["webapp-e2e", "extension-e2e"]) {
			assert.match(job(build, name), /actions\/setup-java@/u);
			assert.doesNotMatch(job(build, name), /setup-caches|gradlew/u);
		}
	});

	void test("Gradle lock changes rebuild and verify the shipped server", async () => {
		const build = await readFile("server/build.gradle.kts", "utf8");
		assert.match(build, /lockAllConfigurations\(\)/u);
		assert.match(build, /lockMode\.set\(LockMode\.STRICT\)/u);
		const workflow = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
		const filter = step(workflow, ["jobs", "detect-changes"], "dorny/paths-filter");
		const filters = asRecord(parseDocument(String(filter.get("filters"))).toJSON(), "CI filters");
		for (const gate of ["server-image", "e2e", "extension-e2e", "pmd-canary"]) {
			const paths = asArray(filters[gate], gate);
			for (const input of [
				"server/application/gradle.lockfile",
				"server/settings-gradle.lockfile",
				"server/buildscript-gradle.lockfile",
			]) {
				assert.ok(paths.includes(input), `${gate} must include ${input}`);
			}
		}
		for (const gate of ["e2e", "extension-e2e"]) {
			assert.ok(asArray(filters[gate], `${gate} paths`).includes(".java-version"));
		}
	});

	void test("test-report inputs use permitted expressions and annotate every failed test leg", async () => {
		const reporters = new Set<string>();
		for (const [file, source] of await workflowSources()) {
			visit(parseDocument(source), {
				Map(_key, declaration) {
					if (!String(declaration.get("uses")).startsWith("dorny/test-reporter@")) {
						return;
					}
					const inputs = stepInputs(declaration);
					const template = asString(inputs.get("max-annotations"), `${file} max-annotations`);
					const expression = /^\$\{\{(?<body>[\s\S]+)\}\}$/u.exec(template)?.groups?.body;
					assert.ok(isSet(expression), `${file} must calculate annotation count`);
					// Status functions are available in step `if`, not action `with` inputs.
					// No custom status functions are registered: the native expression parser rejects them.
					const parsed = new Parser(
						new Lexer(expression).lex().tokens,
						["job", "steps"],
						[],
					).parse();
					const name = String(inputs.get("name"));
					reporters.add(`${file}: ${name}`);
					for (const status of ["success", "failure", "cancelled"]) {
						for (const tests of ["success", "failure", "skipped"]) {
							const context: unknown = JSON.parse(
								JSON.stringify({ job: { status }, steps: { tests: { outcome: tests } } }),
								data.reviver,
							);
							assert.ok(context instanceof data.Dictionary);
							const failed = status === "failure";
							assert.equal(
								new Evaluator(parsed, context).evaluate().coerceString(),
								failed ? "50" : "0",
								`${file}: ${name}, ${status}, tests=${tests}`,
							);
						}
					}
				},
			});
		}
		assert.equal(reporters.size, 5);
	});

	void test("security mutation checks follow their Gradle inputs and compile the tests once", async () => {
		const workflow = parseDocument(
			await readFile(".github/workflows/security-mutation.yml", "utf8"),
		);
		const node = workflow.getIn(["on", "pull_request", "paths"]);
		assert.ok(isSeq(node));
		const paths = asArray(node.toJSON(), "mutation paths");
		for (const input of [
			".github/actions/setup-caches/**",
			".java-version",
			"scripts/run-gradlew.ts",
		]) {
			assert.ok(paths.includes(input), `security mutation checks must include ${input}`);
		}
		// The compile step and PIT share one value, so PIT does not recompile the tests.
		assert.equal(
			workflow.getIn(["jobs", "pitest", "env", "ORG_GRADLE_PROJECT_compileAnalysis"]),
			"false",
		);
	});

	void test("every CI/CD run validates the Gradle wrapper in a job without a condition", async () => {
		// Scorecard exempts the committed wrapper JAR only for a successful run of this file at the
		// latest commit that contains the validation action.
		const workflow = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
		assert.equal(workflow.getIn(["jobs", "detect-changes", "if"]), undefined);
		assert.equal(workflow.getIn(["jobs", "detect-changes", "needs"]), undefined);
		const steps = workflow.getIn(["jobs", "detect-changes", "steps"]);
		assert.ok(isSeq(steps));
		const validation = steps.items.find(
			(item) =>
				isMap(item) && String(item.get("uses")).startsWith("gradle/actions/wrapper-validation@"),
		);
		assert.ok(isMap(validation), "Detect changes validates the Gradle wrapper");
		assert.equal(validation.get("if"), undefined);
	});

	void test("changes to the PMD canary exercise it even without server source changes", async () => {
		const workflow = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
		const filter = step(workflow, ["jobs", "detect-changes"], "dorny/paths-filter");
		const filters = asRecord(parseDocument(String(filter.get("filters"))).toJSON(), "CI filters");
		const paths = asArray(filters["pmd-canary"], "PMD canary paths");
		for (const input of [
			"scripts/check-pmd-canary.ts",
			"scripts/check-pmd-canary.test.ts",
			"vite.config.ts",
		]) {
			assert.ok(paths.includes(input), `PMD canary must include ${input}`);
		}
	});

	void test("every Gradle build installs the trusted runtime compiler first", async () => {
		for (const [file, source] of await workflowSources()) {
			const jobs = parseDocument(source).get("jobs");
			assert.ok(isMap(jobs), file);
			for (const { key, value } of jobs.items) {
				if (!isMap(value)) {
					continue;
				}
				const steps = value.get("steps");
				if (!isSeq(steps)) {
					continue;
				}
				let installed = false;
				const conditionalInstalls = new Set<string>();
				for (const declaration of steps.items) {
					if (!isMap(declaration)) {
						continue;
					}
					const condition = declaration.get("if");
					const installsDependencies =
						declaration.get("uses") === "./.github/actions/setup-toolchain" &&
						declaration.getIn(["with", "install"]) === "frozen";
					if (installsDependencies && condition === undefined) {
						installed = true;
					}
					if (installsDependencies && typeof condition === "string") {
						conditionalInstalls.add(condition);
					}
					const command = declaration.get("run");
					if (typeof command !== "string" || !/\.\/gradlew\b/u.test(command)) {
						continue;
					}
					// Dependency reporting resolves metadata without running the resource build.
					if (
						/^\.\/gradlew dependencies buildEnvironment --no-configuration-cache\s*$/u.test(command)
					) {
						continue;
					}
					// The production classes need no Node: only `processResources` reads the compiled agent runtime.
					if (
						JSON.stringify(command.match(/^.*\.\/gradlew\b.*$/gmu)) ===
						JSON.stringify(["  ./gradlew :application:compileJava -PcompileAnalysis=false 9>&-"])
					) {
						continue;
					}
					// The test classes need no Node, because this compile leaves out the main resources.
					if (
						command ===
						"./gradlew :application:compileTestJava -PcompileAnalysis=false -x :application:processResources"
					) {
						continue;
					}
					assert.ok(
						installed || (typeof condition === "string" && conditionalInstalls.has(condition)),
						`${file}:${String(key)} must install frozen dependencies before Gradle under the same condition`,
					);
				}
			}
		}
	});

	void test("the package job uploads once and fails when its server compile failed or recorded no result", async () => {
		const orchestrator = await readFile(".github/workflows/cicd.yml", "utf8");
		const packageJob = job(orchestrator, "server-package");
		// The production classes compile beside the install and the web app. Both Gradle calls share the
		// property, or the second one compiles them again.
		assert.match(
			packageJob,
			/^ +\.\/gradlew :application:compileJava -PcompileAnalysis=false 9>&-$/mu,
		);
		// The wait also runs after a failed install or web app build. A compile without a recorded result fails.
		const packagePath = ["jobs", "server-package"];
		const finish = namedStep(parseDocument(orchestrator), packagePath, "Finish the server compile");
		assert.match(
			asString(finish.get("if"), "the condition of the wait"),
			/^\$\{\{ !cancelled\(\) && steps\.compile\.outcome == 'success' \}\}$/u,
		);
		const wait = asString(finish.get("run"), "the wait for the server compile");
		assert.match(wait, /^flock "\$dir\/lock" true$/mu);
		assert.match(
			wait,
			/^\[ -s "\$dir\/status" \] \|\| \{ .*exit 1; \}\nexit "\$\(cat "\$dir\/status"\)"$/mu,
		);
		// One upload, through the retries.
		assert.equal((packageJob.match(/actions\/upload-artifact@/gu) ?? []).length, 0);
		assert.equal(
			(packageJob.match(/uses: \.\/\.github\/actions\/upload-artifact-retry$/gmu) ?? []).length,
			1,
		);
	});

	void test("packages the server once and runs every artifact gate against it", async () => {
		const browserSource = await readFile(".github/workflows/ci-browser-tests.yml", "utf8");
		const build =
			(await readFile(".github/workflows/ci-build.yml", "utf8")) +
			browserSource.split("jobs:\n")[1];
		const orchestrator = await readFile(".github/workflows/cicd.yml", "utf8");
		const packageJob = job(orchestrator, "server-package");
		const packaging = /^\s+run: (?<command>\.\/gradlew .*)$/mu.exec(packageJob)?.groups?.command;
		assert.ok(isSet(packaging));
		assert.match(packaging, /:application:bootJar/u);
		// The suites read the test resources from this artifact. The image must not wait for the test classes.
		assert.match(packaging, /:application:processTestResources/u);
		assert.doesNotMatch(packageJob, /testClasses|compileTestJava|classes\/java\/test/u);
		// The image waits for this JAR, and the analysis does not change its classes, so it runs in
		// the server quality leg, after that leg's other Gradle gate: one build per checkout.
		assert.match(packaging, / -PcompileAnalysis=false(?:\s|$)/u);
		const config = await readFile("vite.config.ts", "utf8");
		assert.match(config, /"ci:server": group\(\[[^\]]*"gate:server-test-analysis"/u);
		assert.match(
			config,
			/"gate:server-test-analysis": run\(`\$\{gradlew\} :application:compileTestJava --quiet`, \{\s*dependsOn: \["gate:server"\],/u,
		);
		for (const name of ["server-api", "server-database-1", "postgres-drill"]) {
			const consumer = job(build, name);
			assert.doesNotMatch(consumer, /needs:/u);
			assert.match(consumer, /uses: \.\/\.github\/actions\/restore-server-build/u);
			// Goals against the restored classes; a lifecycle phase would compile again.
			assert.doesNotMatch(
				consumer,
				/gradlew[^\n]* :(?:application|generated-clients):(?:compileJava|compileTestJava|bootJar|classes|testClasses)(?:\s|$)/u,
			);
		}
		assert.match(
			job(build, "server-database-1"),
			/:application:databaseTest -PpackagedServer=true --max-workers=4$/mu,
		);
		// Without the hand-off, each of the four JVMs would build the Dockerfile and the job would still pass.
		const database = parseDocument(build);
		const databaseSteps = database.getIn(["jobs", "server-database-1", "steps"]);
		assert.ok(isSeq(databaseSteps));
		const resolved = databaseSteps.items.find(
			(candidate) =>
				isMap(candidate) && candidate.get("uses") === "./.github/actions/postgres-image",
		);
		assert.ok(isMap(resolved));
		assert.equal(
			namedStep(database, ["jobs", "server-database-1"], "Run database contract tests").getIn([
				"env",
				"HEPHAESTUS_TEST_POSTGRES_IMAGE",
			]),
			resolved.getIn(["with", "tag"]),
		);
		assert.match(job(build, "server-api"), /HEPHAESTUS_APPLICATION_JAR/u);
		// The drills migrate from the JAR this job restored, never from the checkout's resources.
		const drill = parseDocument(build);
		const drillSteps = drill.getIn(["jobs", "postgres-drill", "steps"]);
		assert.ok(isSeq(drillSteps));
		const restored = drillSteps.items.find(
			(candidate) =>
				isMap(candidate) &&
				candidate.get("uses") === "./.github/actions/restore-server-build" &&
				candidate.getIn(["with", "phase"]) === "wait",
		);
		assert.ok(isMap(restored));
		assert.equal(restored.get("id"), "server");
		for (const drillName of ["backup-restore", "pitr"]) {
			assert.equal(
				namedStep(drill, ["jobs", "postgres-drill"], `Run the PostgreSQL ${drillName} drill`).getIn(
					["env", "HEPHAESTUS_APPLICATION_JAR"],
				),
				`\${{ steps.server.outputs.executable-jar }}`,
			);
		}
		const changedPaths = step(
			parseDocument(orchestrator),
			["jobs", "detect-changes"],
			"dorny/paths-filter",
		);
		const filters = asRecord(
			parseDocument(asString(changedPaths.get("filters"), "filters")).toJS(),
			"filters",
		);
		const drillInputs = asArray(filters["build-config"], "build-config paths");
		for (const file of [
			"scripts/postgres-backup-restore-test.ts",
			"scripts/postgres-pitr-test.ts",
			"scripts/postgres-init-test.ts",
			"scripts/lib/database-migration.ts",
		]) {
			assert.ok(drillInputs.includes(file), `${file} must select the recovery drills`);
		}
		// Each file that the drills read selects them on a pull request (the postgres-drill filter).
		const drillFilter = asArray(filters["postgres-drill"], "postgres-drill paths").map((pattern) =>
			asString(pattern, "path pattern"),
		);
		for (const file of [
			"docker/postgres/Dockerfile",
			"docker/postgres/initdb/10-roles.sh",
			"deploy/postgresql/pgbackrest.conf",
			"deploy/chart/hephaestus/files/database-quiet.sql",
			"deploy/chart/hephaestus/files/database-roles.sh",
			"deploy/chart/hephaestus/files/database-roles.sql",
			"deploy/chart/hephaestus/files/restore-clone-lockdown.sql",
			"deploy/chart/hephaestus/files/restore-close-public-pages.sql",
			"deploy/chart/hephaestus/files/scram-sha-256.pl",
			"scripts/postgres-backup-restore-test.ts",
			"scripts/postgres-pitr-test.ts",
			"scripts/lib/database-migration.ts",
			"scripts/lib/database-roles.ts",
			"scripts/lib/env.ts",
			"scripts/lib/process.ts",
			"scripts/lib/restore-probe.ts",
			".github/actions/postgres-image/action.yml",
		]) {
			assert.ok(
				drillFilter.some((pattern) => minimatch(file, pattern, { dot: true })),
				`${file} must select the PostgreSQL drills on a pull request`,
			);
		}
		// docs/contributor/ci-cd.mdx § Parallelism and concurrency owns action-context setup ordering.
		for (const [file, names] of [
			[".github/workflows/ci-build.yml", ["server-api", ...databaseWorkers, "postgres-drill"]],
			[".github/workflows/ci-browser-tests.yml", ["webapp-e2e", "extension-e2e"]],
			[".github/workflows/ci-tests.yml", ["server-verification", "server-integration"]],
		] as const) {
			const workflow = parseDocument(await readFile(file, "utf8"));
			for (const name of names) {
				const steps = workflow.getIn(["jobs", name, "steps"]);
				assert.ok(isSeq(steps));
				const firstCommand = steps.items.findIndex((item) => isMap(item) && item.has("run"));
				assert.ok(firstCommand > 0, `${name} prepares its consumer before running it`);
				const preparation = steps.items.slice(0, firstCommand);
				assert.ok(
					preparation.every(
						(item) => isMap(item) && item.has("uses") && item.get("background") !== true,
					),
					`${name} must finish each action before starting the next`,
				);
				const uses = preparation.map((item) => {
					assert.ok(isMap(item));
					return String(item.get("uses"));
				});
				if (uses.includes("./.github/actions/setup-browsers")) {
					assert.ok(
						uses.indexOf("./.github/actions/setup-toolchain") <
							uses.indexOf("./.github/actions/setup-browsers") &&
							uses.includes("./.github/actions/setup-toolchain"),
						`${name} installs its toolchain before browsers`,
					);
				}
				assert.ok(
					uses.some(
						(action) =>
							action === "./.github/actions/restore-server-build" ||
							action === "./.github/actions/download-artifact-retry",
					),
					`${name} does not hold the packaged server before its consumer`,
				);
			}
		}

		for (const name of ["webapp-e2e", "extension-e2e"]) {
			const e2e = job(build, name);
			assert.doesNotMatch(e2e, /needs:/u);
			assert.equal((e2e.match(/actions\/download-artifact-retry$/gmu) ?? []).length, 1);
			assert.match(e2e, /name: Upload diagnostics\s+if: always\(\)/u);
			assert.match(e2e, /e2e-server\.log/u);
			assert.match(e2e, /http:\/\/localhost:8080\/readyz/u);
			assert.doesNotMatch(e2e, /actuator\/health\/liveness/u);
		}
		// The browser suites need the JAR, so either one's paths must start the package job.
		for (const filter of ["e2e", "extension-e2e"]) {
			assert.match(
				job(orchestrator, "server-package"),
				new RegExp(`needs\\.detect-changes\\.outputs\\.${escapeRegExp(filter)} == 'true'`, "u"),
			);
		}
		// The server image is built from this run's packaged JAR, never recompiled.
		const image = job(orchestrator, "Image-build");
		assert.match(image, /needs: \[detect-changes, server-package, Security\]/u);
		assert.match(image, /application-artifact: server-build-\$\{\{ github\.run_id \}\}/u);
		assert.match(image, /needs\.server-package\.result == 'success'/u);

		// The suites run the packaged classes rather than compiling the tests once per job.
		const tests = await readFile(".github/workflows/ci-tests.yml", "utf8");
		assert.equal(
			parseDocument(tests).getIn(["env", "ORG_GRADLE_PROJECT_packagedServer"]),
			"true",
			"Every Gradle invocation in the suites consumes the restored classes",
		);
		for (const [name, command] of [
			[
				"server-verification",
				/if: env\.TEST_TIER == 'architecture'\n\s+run: vp run test:server:selection :application:architectureTest --max-workers=4\n[\s\S]*if: env\.TEST_TIER == 'unit'\n\s+run: vp run test:server:unit --max-workers=4\n/u,
			],
			["server-integration", /vp run test:server:integration/u],
		] as const) {
			const suite = job(tests, name);
			assert.match(suite, command);
			assert.match(suite, /uses: \.\/\.github\/actions\/restore-server-build/u);
			assert.doesNotMatch(suite, /^ {4}needs:/mu);
		}
		for (const suites of ["Build", "Test"]) {
			assert.match(
				job(orchestrator, suites),
				/needs: \[detect-changes, server-package, server-test-classes\]/u,
			);
			// Classes skipped while the suites are selected must fail them, never skip them.
			assert.match(job(orchestrator, suites), /needs\.server-test-classes\.result != 'failure'/u);
			assert.doesNotMatch(
				job(orchestrator, suites),
				/needs\.server-test-classes\.result == 'success'/u,
			);
		}
		// The same holds for a skipped package.
		assert.match(job(orchestrator, "Test"), /needs\.server-package\.result != 'failure'/u);
		assert.doesNotMatch(job(orchestrator, "Test"), /needs\.server-package\.result == 'success'/u);
		// One output decides the suites, and packaging reads the same one, so they cannot disagree.
		assert.match(
			job(orchestrator, "Test"),
			/needs\.detect-changes\.outputs\.server-tests == 'true'/u,
		);
		assert.match(
			job(orchestrator, "server-package"),
			/needs\.detect-changes\.outputs\.server-tests == 'true'/u,
		);

		const reusable = await readFile(".github/workflows/ci-images.yml", "utf8");
		const packBuilds = [
			...reusable.replaceAll(/\\\n\s*/gu, " ").matchAll(/^\s+pack build .*$/gmu),
		].map((match) => match[0]);
		assert.ok(packBuilds.length > 0, "the buildpacks path must call pack build");
		for (const packBuild of packBuilds) {
			for (const flag of [
				"--path",
				"--descriptor",
				"--run-image",
				"--pull-policy if-not-present",
				"dependencies[@]",
			]) {
				assert.ok(packBuild.includes(flag), `pack build must pass ${flag}`);
			}
		}
		// One invocation exports to the registry; the fork path builds the same image locally.
		assert.equal(packBuilds.filter((call) => call.includes("--publish")).length, 1);
		for (const [file, source] of await workflowSources()) {
			assert.doesNotMatch(source, /bootBuildImage/u, `${file} must build the image from the JAR`);
		}
	});

	void test("the test classes compile beside the package and carry no main class, secret or write permission", async () => {
		const workflow = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
		const jobPath = ["jobs", "server-test-classes"];
		assert.deepEqual(needsOf(workflow, "server-test-classes"), ["detect-changes"]);
		const definition = asRecord(workflow.toJS(), "cicd.yml").jobs;
		const compiled = asRecord(asRecord(definition, "jobs")["server-test-classes"], "job");
		assert.deepEqual(compiled.permissions, { contents: "read" });
		assert.doesNotMatch(JSON.stringify(compiled), /secrets\.|github\.token|cache-write/u);
		assert.equal(
			runScript(workflow, jobPath, "Compile the test classes"),
			"./gradlew :application:compileTestJava -PcompileAnalysis=false -x :application:processResources",
		);
		// Every suite must run the main classes that ship, so this job uploads its test classes alone.
		const uploads = asArray(compiled.steps, "steps")
			.map((item) => asRecord(item, "step"))
			.filter(({ uses }) => String(uses).includes("upload-artifact"));
		assert.deepEqual(
			uploads.map((item) => item.with),
			[
				{
					name: `server-test-classes-\${{ github.run_id }}`,
					path: "server/application/build/classes/java/test",
					"if-no-files-found": "error",
					"retention-days": 1,
					"compression-level": 0,
				},
			],
		);
	});

	void test("only the jobs that run Gradle suites restore the test classes", async () => {
		const suites: string[] = [];
		const restores: string[] = [];
		for (const [file, source] of await workflowSources()) {
			const document = parseDocument(source);
			const jobs = document.get("jobs");
			assert.ok(isMap(jobs), file);
			for (const { key } of jobs.items) {
				const steps = document.getIn(["jobs", String(key), "steps"]);
				if (!isSeq(steps)) {
					continue;
				}
				const declared = steps.items.filter(isMap);
				const restored = declared.filter(
					(item) => item.get("uses") === "./.github/actions/restore-server-build",
				);
				const runsSuite = declared.some((item) =>
					/test:server:(?:unit|integration|courses)|:application:databaseTest/u.test(
						String(item.get("run")),
					),
				);
				// A job without the restore, such as a measurement in ci-profile.yml, compiles its own classes.
				if (runsSuite && restored.length > 0) {
					suites.push(`${file}: ${String(key)}`);
				}
				const given = restored.map((item) => item.getIn(["with", "test-classes"]));
				if (given.every((name) => name === undefined)) {
					continue;
				}
				// The wait ends the download that the start began, so both get the same name.
				assert.deepEqual(
					given,
					Array.from({ length: 2 }, () => `\${{ env.SERVER_TEST_CLASSES_ARTIFACT }}`),
					`${file}: ${String(key)}`,
				);
				assert.equal(
					document.getIn(["env", "SERVER_TEST_CLASSES_ARTIFACT"]),
					`server-test-classes-\${{ github.run_id }}`,
				);
				restores.push(`${file}: ${String(key)}`);
			}
		}
		for (const name of databaseWorkers) {
			assert.ok(suites.includes(`.github/workflows/ci-build.yml: ${name}`));
		}
		assert.ok(suites.includes(".github/workflows/ci-tests.yml: server-verification"));
		assert.deepEqual(restores, suites);
	});

	void test("routes tooling-only changes away from server infrastructure", async () => {
		const source = await readFile(".github/workflows/cicd.yml", "utf8");
		const detection = job(source, "detect-changes");
		const tooling = pathFilter(detection, "tooling");
		for (const pattern of [
			"docs/**",
			".vscode/settings.json",
			"**/AGENTS.md",
			"**/CLAUDE.md",
			// gate:dependency-baseline runs on this leg and reads these.
			"security/dependency-baseline.json",
			"security/retired-dependencies.json",
			"**/pnpm-lock.yaml",
		]) {
			assert.match(tooling, new RegExp(`- '${escapeRegExp(pattern)}'`, "u"));
		}
		assert.doesNotMatch(pathFilter(detection, "server"), /- 'docs\/\*\*'/u);
		assert.match(pathFilter(detection, "postgres-image"), /- 'docker\/postgres\/\*\*'/u);
		assert.match(pathFilter(detection, "server-image"), /- 'patches\/\*\*'/u);
		// The server image packages the hash of the review engine, and that hash reads all of runtime/src.
		assert.match(pathFilter(detection, "server-image"), /- 'runtime\/src\/\*\*'/u);
	});

	void test("generates verified Gradle snapshots without giving pull request code write access", async () => {
		const source = await readFile(".github/workflows/dependency-graph.yml", "utf8");
		const workflow = parseDocument(source);
		assert.equal(workflow.get("name"), "Security / Gradle dependency graph");
		assert.equal(workflow.getIn(["jobs", "generate", "permissions", "contents"]), "read");
		assert.doesNotMatch(
			source,
			/: write|verification=off|write-verification-metadata|dependency-submission@/u,
		);
		const setup = stepInputs(namedStep(workflow, ["jobs", "generate"], "Set up the Java build"));
		assert.equal(setup.get("dependency-graph"), "generate-and-upload");
		const resolve = namedStep(workflow, ["jobs", "generate"], "Resolve the dependency graph");
		assert.equal(resolve.get("working-directory"), "server");
		assert.equal(
			resolve.get("run"),
			"./gradlew dependencies buildEnvironment --no-configuration-cache",
		);
		assert.equal(
			workflow.getIn(["jobs", "generate", "env", "GITHUB_DEPENDENCY_GRAPH_JOB_CORRELATOR"]),
			"server",
		);
		assert.equal(
			namedStep(workflow, ["jobs", "generate"], "Require the snapshot").get("run"),
			"test -s dependency-graph-reports/server.json",
		);
		const action = parseDocument(await readFile(".github/actions/setup-caches/action.yml", "utf8"));
		assert.equal(action.getIn(["inputs", "dependency-graph", "default"]), "disabled");
	});

	void test("dependency reporting runs, with the Gradle snapshot it reads, when a dependency input changes", async () => {
		const globs = await pullRequestPaths(".github/workflows/dependency-review.yml");
		// Without the head snapshot, the review spends its whole retry window waiting for one.
		assert.deepEqual(await pullRequestPaths(".github/workflows/dependency-graph.yml"), globs);
		const requiresReport = (file: string) =>
			globs.some((pattern) => minimatch(file, pattern, { dot: true }));
		const tracked = spawnSync(
			"git",
			[
				"ls-files",
				"--",
				":(glob)**/package.json",
				":(glob)**/pnpm-lock.yaml",
				":(glob)**/pnpm-workspace.yaml",
				":(glob)**/*.gradle.kts",
				":(glob)**/*gradle.lockfile",
				":(glob)server/gradle/**",
				":(glob)android/gradle/**",
				":(glob).github/workflows/**",
				":(glob).github/actions/**",
			],
			{ encoding: "utf8", env: environmentWithoutGitRepository() },
		);
		assert.equal(tracked.status, 0, tracked.stderr);
		const manifests = tracked.stdout.trim().split("\n");
		assert.ok(manifests.includes("server/application/gradle.lockfile"));
		assert.deepEqual(
			manifests.filter((file) => !requiresReport(file)),
			[],
			"every manifest the dependency graph reads selects the review",
		);
		for (const [file, expected] of [
			["pnpm-workspace.yaml", true],
			["runtime/package.json", true],
			["server/gradle.properties", true],
			["android/gradle.properties", true],
			["android/gradle/libs.versions.toml", true],
			["android/app/src/main/AndroidManifest.xml", false],
			[".github/dependency-review-config.yml", true],
			[".changeset/review-progress.md", false],
			["docs/user/reviews.mdx", false],
			["server/application/src/main/java/Application.java", false],
			["server/application/src/main/resources/application.yml", false],
			["webapp/src/main.tsx", false],
		] as const) {
			assert.equal(requiresReport(file), expected, file);
		}
	});

	// A merge group on a new Gradle version downloads the distribution before any cache can hold it,
	// so one slow read must not fail the build.
	void test("the Gradle wrapper retries a slow or failed distribution download", async () => {
		for (const file of [
			"server/gradle/wrapper/gradle-wrapper.properties",
			"android/gradle/wrapper/gradle-wrapper.properties",
		]) {
			const text = await readFile(file, "utf8");
			const properties = new Map(
				text
					.split("\n")
					.filter((line) => line.includes("="))
					.map((line) => [line.slice(0, line.indexOf("=")), line.slice(line.indexOf("=") + 1)]),
			);
			assert.ok(Number(properties.get("retries")) >= 3, `${file} retries`);
			assert.ok(Number(properties.get("retryBackOffMs")) >= 1000, `${file} retryBackOffMs`);
			assert.ok(Number(properties.get("networkTimeout")) >= 30_000, `${file} networkTimeout`);
		}
	});
});
