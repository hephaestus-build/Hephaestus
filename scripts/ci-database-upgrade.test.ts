import assert from "node:assert/strict";
import { existsSync, readFileSync } from "node:fs";
import path from "node:path";
import { test } from "node:test";

import { parse, parseDocument } from "yaml";

import { pathFilters } from "./check-affected.ts";
import { evaluateTierOutput, expandExpressions, jobRuns } from "./ci-contract-support.ts";
import { asArray, isRecord } from "./lib/json.ts";

const java = "server/application/src/main/java/de/tum/cit/aet/hephaestus";
const workflow = (name: string): Record<string, unknown> => {
	const parsed: unknown = parse(readFileSync(`.github/workflows/${name}`, "utf8"));
	assert.ok(isRecord(parsed));
	return parsed;
};
const record = (value: unknown, what: string): Record<string, unknown> => {
	assert.ok(isRecord(value), what);
	return value;
};

void test("a main push or merge group that changes the upgrade inputs runs it on its own images", () => {
	const cicd = workflow("cicd.yml");
	assert.deepEqual(record(record(cicd.on, "on").push, "push").branches, ["main"]);
	const jobs = record(cicd.jobs, "jobs");
	const filter =
		pathFilters(readFileSync(".github/workflows/cicd.yml", "utf8"))["database-upgrade"] ?? [];
	for (const input of [
		".github/workflows/release-upgrade.yml",
		".migration/upgrade-order.md",
		"MIGRATION.md",
		"docker/postgres/Dockerfile",
		"deploy/platform/hephaestus-postgres-upgrade-space.sh",
		"scripts/postgres-major-upgrade-test.ts",
		"scripts/release-upgrade-test.ts",
		"scripts/resolve-release-upgrade-images.ts",
		"scripts/lib/upgrade-floor.ts",
		"scripts/lib/release-upgrade-fingerprint.ts",
		"scripts/lib/changelog-xml.ts",
		"scripts/lib/cutover-seeds.ts",
		"scripts/lib/database-roles.ts",
		"scripts/lib/migration-guide.ts",
		"scripts/lib/previous-release.ts",
		"server/application/src/main/resources/db/master.xml",
		"server/application/src/main/resources/db/changelog/next/a.xml",
		"server/application/src/main/resources/db/schema-fingerprint.sql",
		"server/application/src/main/java/de/tum/cit/aet/hephaestus/platform/persistence/UpgradeFloor.java",
		"server/application/src/test/resources/db/cutover-seeds/a.seed.sql",
		"server/application/src/test/resources/db/practice-native/assert-migrated.sql",
		"server/application/src/test/resources/db/practice-native/result-parent.sql",
		`${java}/workspaces/WorkspaceCreationService.java`,
		`${java}/workspaces/WorkspaceRegistryController.java`,
		`${java}/workspaces/dto/CreateWorkspaceRequestDTO.java`,
		`${java}/workspaces/spi/FirstSource.java`,
		`${java}/connections/connection/ConnectedFirstSource.java`,
		`${java}/connections/provider/calls/ProviderReads.java`,
		`${java}/connections/provider/github/client/GitHubRest.java`,
		`${java}/connections/provider/github/connection/GitHubTokenCheck.java`,
		`${java}/connections/provider/gitlab/client/GitLabClient.java`,
		`${java}/connections/provider/gitlab/connection/GitLabTokenCheck.java`,
	]) {
		if (input.startsWith(java)) {
			assert.ok(existsSync(input), `${input} moved: name its new path in the filter`);
		}
		assert.ok(
			filter.some((glob) => path.posix.matchesGlob(input, glob)),
			`Changes to ${input} must run the upgrade`,
		);
	}
	for (const input of [
		"scripts/release-upgrade-paths.test.ts",
		`${java}/workspaces/WorkspaceMembershipService.java`,
		`${java}/connections/provider/slack/client/SlackClient.java`,
	]) {
		assert.ok(
			!filter.some((glob) => path.posix.matchesGlob(input, glob)),
			`Changes to ${input} must not run the upgrade`,
		);
	}

	const outputs = record(record(jobs["detect-changes"], "detect-changes").outputs, "outputs");
	for (const event of ["push", "merge_group", "pull_request", "workflow_dispatch"]) {
		for (const changed of ["true", "false"]) {
			assert.equal(
				evaluateTierOutput(String(outputs["seeded-upgrade"]), event, {
					filter: { "database-upgrade": changed },
				}),
				String(changed === "true" && (event === "push" || event === "merge_group")),
				`${event} with upgrade inputs changed=${changed}`,
			);
		}
	}
	for (const event of ["push", "merge_group", "pull_request"]) {
		assert.equal(
			evaluateTierOutput(String(outputs["server-image"]), event, {
				filter: { "database-upgrade": "true" },
			}),
			String(event === "merge_group"),
			`${event} server image`,
		);
	}

	const upgrade = record(jobs["Database-upgrade"], "Database-upgrade");
	assert.equal(upgrade.uses, "./.github/workflows/release-upgrade.yml");
	assert.deepEqual(upgrade.needs, ["detect-changes", "Security", "Image-build"]);
	assert.match(String(upgrade.if), /needs\.detect-changes\.outputs\.seeded-upgrade == 'true'/u);
	// Without a version or an image, the reusable workflow resolves the last release, the images that this
	// run built, and any other image by the tagging commit. The drill's own files come from the commit that
	// the images were built from.
	assert.deepEqual(upgrade.with, {
		"candidate-sha": `\${{ github.event.pull_request.head.sha || github.sha }}`,
		"candidate-source-sha": `\${{ github.sha }}`,
		"built-images": `\${{ needs.Image-build.outputs.amd64-digests }}`,
	});

	const gate = record(jobs["all-ci-passed"], "all-ci-passed");
	assert.ok(Array.isArray(gate.needs) && gate.needs.includes("Database-upgrade"));
	// A selected upgrade must pass.
	assert.match(
		JSON.stringify(gate.steps),
		/needs\.detect-changes\.outputs\.seeded-upgrade == 'true' && needs\.Database-upgrade\.result != 'success'/u,
	);
	const images = record(record(jobs["Image-build"], "Image-build").with, "Image-build.with");
	assert.match(
		String(images.postgres),
		/needs\.detect-changes\.outputs\.seeded-upgrade == 'true'/u,
	);

	const call = record(
		record(workflow("release-upgrade.yml").on, "on").workflow_call,
		"workflow_call",
	);
	for (const [name, input] of Object.entries(record(call.inputs, "inputs"))) {
		assert.equal(record(input, name).required, false, `${name} is optional for the merge group`);
	}
});

void test("both upgrade jobs resolve the images before they run the drill", () => {
	const jobs = record(workflow("release-upgrade.yml").jobs, "jobs");
	for (const [name, script] of [
		["upgrade", "release-upgrade-test.ts"],
		["postgres-major", "postgres-major-upgrade-test.ts"],
	] as const) {
		const job = record(jobs[name], name);
		assert.equal(job.if, undefined);
		assert.equal(job["continue-on-error"], undefined);
		const steps = asArray(job.steps, name).map((step) => record(step, name));
		const setup = steps.find((step) => step.uses === "./.github/actions/setup-toolchain");
		assert.ok(setup);
		assert.deepEqual(setup.with, name === "upgrade" ? { install: "frozen" } : undefined);
		const resolve = steps.findIndex((step) => step.id === "images");
		const run = steps.findIndex((step) => String(step.run).startsWith(`node scripts/${script} `));
		assert.ok(steps.indexOf(setup) < resolve && resolve < run, name);
		assert.equal(steps[run]?.if, undefined);
		assert.equal(steps[run]?.["continue-on-error"], undefined);
	}
});

void test("a workflow-only drill change packages the server and requires both published images", () => {
	const document = parseDocument(readFileSync(".github/workflows/cicd.yml", "utf8"));
	const event = "merge_group";
	const filter = { "database-upgrade": "true", "ci-config": "true" };
	const output = (name: string): string =>
		evaluateTierOutput(String(document.getIn(["jobs", "detect-changes", "outputs", name])), event, {
			filter,
		});
	const result = "success";
	const candidate = { server: "sha256:server", postgres: "sha256:postgres" };
	const built = (digests: Record<string, string>) => ({
		result,
		outputs: { "amd64-digests": JSON.stringify(digests) },
	});
	const needs = {
		"detect-changes": {
			result,
			outputs: {
				"any-code": output("any-code"),
				"ci-config": output("ci-config"),
				"seeded-upgrade": output("seeded-upgrade"),
				"server-image": output("server-image"),
				images: "true",
				publishable: "true",
				"queue-images": "[]",
			},
		},
		Security: { result },
		"vulnerability-database": { result },
		"server-package": { result },
		"Image-build": built(candidate),
	};
	assert.equal(needs["detect-changes"].outputs["any-code"], "false");
	for (const job of [
		"vulnerability-database",
		"server-package",
		"Image-build",
		"Docker",
		"Database-upgrade",
	]) {
		assert.ok(jobRuns(document, job, event, needs), `${job} must run`);
	}
	for (const image of ["server", "postgres"]) {
		const selected = document.getIn(["jobs", "Image-build", "with", image]);
		assert.equal(expandExpressions(selected, { needs }), "true", `${image} image must build`);
		assert.ok(
			!jobRuns(document, "Database-upgrade", event, {
				...needs,
				"Image-build": built(
					Object.fromEntries(Object.entries(candidate).filter(([name]) => name !== image)),
				),
			}),
			`upgrade cannot run without the ${image} image`,
		);
	}
	// A push reuses its merge group's images, which it finds under the commit, or builds the others itself.
	const push = (
		queueImages: string[],
		build: { result: string; outputs: Record<string, string> },
		security = "success",
	) =>
		jobRuns(document, "Database-upgrade", "push", {
			"detect-changes": {
				result,
				outputs: {
					"seeded-upgrade": "true",
					publishable: "true",
					"queue-images": JSON.stringify(queueImages),
				},
			},
			Security: { result: security, outputs: {} },
			"Image-build": build,
		});
	const skipped = { result: "skipped", outputs: { "amd64-digests": "" } };
	assert.ok(push(["server", "agent", "postgres"], skipped));
	assert.ok(
		!push(["server", "agent", "postgres"], skipped, "failure"),
		"a refused tree runs nothing",
	);
	assert.ok(push(["server"], built({ postgres: "sha256:postgres" })));
	assert.ok(!push(["server"], skipped), "no job of this run or its merge group built PostgreSQL");
	assert.ok(!push([], skipped));
	assert.ok(!push(["server", "agent", "postgres"], { ...skipped, result: "failure" }));
});

void test("ci:full runs the seeded upgrade on a pull request that builds its images", () => {
	const document = parseDocument(readFileSync(".github/workflows/cicd.yml", "utf8"));
	const event = "pull_request";
	const result = "success";
	const own = "owner/repo";
	const run = (
		full: string | undefined,
		{ changed = "true", repository = own, draft = false, images = "false" } = {},
	) => {
		const output = (name: string): string =>
			evaluateTierOutput(
				String(document.getIn(["jobs", "detect-changes", "outputs", name])),
				event,
				{
					...(full === undefined ? {} : { full }),
					images,
					light: "false",
					filter: { "database-upgrade": changed, server: "true" },
					pullRequest: { draft, head: { repo: { full_name: repository } } },
				},
			);
		const names = [
			"any-code",
			"draft",
			"images",
			"publishable",
			"queue-images",
			"seeded-upgrade",
			"server-image",
			"upgrade-postgres",
		];
		return Object.fromEntries(names.map((name) => [name, output(name)]));
	};

	const selected = run("true");
	assert.equal(selected["seeded-upgrade"], "true");
	const needs = {
		"detect-changes": { result, outputs: selected },
		Security: { result },
		"vulnerability-database": { result },
		"server-package": { result },
		"Image-build": {
			result,
			outputs: { "amd64-digests": '{"server":"sha256:server","postgres":"sha256:postgres"}' },
		},
	};
	for (const job of ["server-package", "Image-build", "Docker", "Database-upgrade"]) {
		assert.ok(jobRuns(document, job, event, needs), `${job} must run`);
	}
	const build = (input: string) =>
		expandExpressions(document.getIn(["jobs", "Image-build", "with", input]), {
			needs,
		});
	for (const image of ["server", "postgres"]) {
		assert.equal(build(image), "true", `${image} image must build`);
	}
	// The alias job would write the same tag as the build.
	assert.equal(build("postgres_image_changed"), "true");
	assert.equal(run("true", { draft: true, images: "true" })["seeded-upgrade"], "true");

	// The gate requires a selected upgrade, so each run without its images must leave it out.
	for (const [reason, outputs] of [
		["no label", run("false")],
		["an unreadable label", run(undefined)],
		["no upgrade input", run("true", { changed: "false" })],
		["a fork", run("true", { repository: "fork/repo" })],
		["a draft without images", run("true", { draft: true })],
	] as const) {
		assert.equal(outputs["seeded-upgrade"], "false", reason);
	}
});
