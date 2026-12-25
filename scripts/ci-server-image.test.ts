import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";

import { minimatch } from "minimatch";
import { parse } from "yaml";

import { pathFilters } from "./check-affected.ts";
import { evaluateTierOutput, expandExpressions, type TierRun } from "./ci-contract-support.ts";
import { environmentWithoutGitRepository } from "./lib/git-environment.ts";
import { isRecord } from "./lib/json.ts";
import { output } from "./lib/process.ts";

const source = readFileSync(".github/workflows/cicd.yml", "utf8");
const record = (value: unknown, what: string): Record<string, unknown> => {
	assert.ok(isRecord(value), what);
	return value;
};

const filters = pathFilters(source);
const matches = (name: string, file: string) => {
	const globs = filters[name] ?? [];
	return (
		globs.some((glob) => !glob.startsWith("!") && minimatch(file, glob, { dot: true })) &&
		!globs.some((glob) => glob.startsWith("!") && minimatch(file, glob.slice(1), { dot: true }))
	);
};
const listed = await output("git", ["ls-files"], { env: environmentWithoutGitRepository() });
const tracked = listed.split("\n");

void test("a merge group that changes the server image starts that image and its own PostgreSQL image", () => {
	const jobs = record(record(parse(source), "cicd.yml").jobs, "jobs");
	const outputs = record(record(jobs["detect-changes"], "detect-changes").outputs, "outputs");
	assert.match(String(outputs["queue-server-image"]), /github\.event_name == 'merge_group'/u);
	for (const filter of ["server-image", "build-config", "kubernetes"]) {
		assert.match(
			String(outputs["queue-server-image"]),
			new RegExp(`outputs\\.${filter} == 'true'`, "u"),
		);
	}

	// The check's own files run it.
	const serverImage = pathFilters(source)["server-image"] ?? [];
	for (const file of [
		"scripts/server-image-startup.ts",
		"scripts/lib/buildpack-descriptor.ts",
		"scripts/lib/prometheus-text.ts",
		"scripts/kubernetes-chart-render-support.ts",
	]) {
		assert.ok(serverImage.includes(file), `${file} selects the server image`);
	}

	const job = record(jobs["Server-image"], "Server-image");
	assert.deepEqual(job.needs, ["detect-changes", "Image-build"]);
	for (const condition of [
		/needs\.detect-changes\.outputs\.queue-server-image == 'true'/u,
		/fromJSON\(needs\.Image-build\.outputs\.amd64-digests \|\| '\{\}'\)\.server != ''/u,
		/fromJSON\(needs\.Image-build\.outputs\.amd64-digests \|\| '\{\}'\)\.postgres != ''/u,
	]) {
		assert.match(String(job.if), condition);
	}

	// Every selected platform of the merge group's images starts on a runner of its own architecture.
	assert.match(String(outputs.platforms), /'\["linux\/amd64","linux\/arm64"\]'/u);
	const strategy = record(job.strategy, "Server-image.strategy");
	// fail-fast-Server-image waits for the whole job, so a failed leg must cancel the other one.
	assert.equal(strategy["fail-fast"], undefined);
	assert.match(
		String(record(strategy.matrix, "Server-image.strategy.matrix").platform),
		/^\$\{\{ fromJSON\(needs\.detect-changes\.outputs\.startup-platforms\) \}\}$/u,
	);
	assert.match(
		String(job["runs-on"]),
		/matrix\.platform == 'linux\/arm64' && 'ubuntu-24\.04-arm'/u,
	);

	// The startup time is a ratio against main's image on the same runner, so the job passes that image.
	assert.ok(Array.isArray(job.steps), "Server-image.steps");
	const startup = job.steps
		.map((step) => record(step, "step"))
		.find((step) => String(step.run).includes("scripts/server-image-startup.ts"));
	const env = record(startup?.env, "startup env");
	assert.match(String(env.BASE_SERVER_IMAGE), /\/server:main$/u);
	assert.match(String(env.PLATFORM), /^\$\{\{ matrix\.platform \}\}$/u);
	// Each leg starts what the build of its own platform pushed: no index exists yet, and no tag is read.
	const outputsOfBuild = {
		"amd64-digests": '{"server":"sha256:server-amd64","postgres":"sha256:postgres-amd64"}',
		"arm64-digests": '{"server":"sha256:server-arm64","postgres":"sha256:postgres-arm64"}',
	};
	for (const [platform, own] of [
		["linux/amd64", "amd64"],
		["linux/arm64", "arm64"],
	] as const) {
		for (const [variable, image] of [
			["SERVER_IMAGE", "server"],
			["POSTGRES_IMAGE", "postgres"],
		] as const) {
			assert.equal(
				expandExpressions(env[variable], {
					github: { repository_owner: "owner" },
					matrix: { platform },
					needs: { "Image-build": { outputs: outputsOfBuild } },
				}),
				`ghcr.io/owner/${image}@sha256:${image}-${own}`,
			);
		}
	}
	// A leg on the wrong architecture would start another platform's image, so it fails first.
	assert.match(
		String(startup?.run),
		/\{\{\.Server\.Os\}\}\/\{\{\.Server\.Arch\}\}'\)" = "\$PLATFORM" \]/u,
	);
	assert.match(
		String(startup?.run),
		/"\$SERVER_IMAGE" "\$POSTGRES_IMAGE" "\$BASE_SERVER_IMAGE"\n$/u,
	);

	// A merge group aliases nothing, so the job needs this group's own PostgreSQL image.
	const images = record(record(jobs["Image-build"], "Image-build").with, "Image-build.with");
	for (const expression of [images.postgres_image_changed, images.postgres]) {
		assert.match(
			String(expression),
			/needs\.detect-changes\.outputs\.queue-server-image == 'true'/u,
		);
	}

	const gate = record(jobs["all-ci-passed"], "all-ci-passed");
	assert.ok(Array.isArray(gate.needs) && gate.needs.includes("Server-image"));
	assert.match(
		JSON.stringify(gate.steps),
		/needs\.detect-changes\.outputs\.queue-server-image == 'true' && needs\.Server-image\.result != 'success'/u,
	);
});

void test("the arm64 image starts for a change that can break one platform alone, and when the selection is unknown", () => {
	const jobs = record(record(parse(source), "cicd.yml").jobs, "jobs");
	const outputs = record(record(jobs["detect-changes"], "detect-changes").outputs, "outputs");
	const platforms = (run: TierRun) =>
		evaluateTierOutput(String(outputs["startup-platforms"]), "merge_group", run);
	const both = '["linux/amd64","linux/arm64"]';
	const unselected = { "server-image-platform": "false" };
	assert.equal(platforms({ filter: unselected }), '["linux/amd64"]');
	assert.equal(platforms({ filter: { "server-image-platform": "true" } }), both);
	assert.equal(platforms({ filter: {} }), both, "a missing selection starts both");
	assert.equal(platforms({ filter: unselected, unnamedPath: "true" }), both);
	assert.equal(platforms({ filter: unselected, releaseCandidate: "true" }), both);

	for (const file of [
		".github/actions/setup-helm/action.yml",
		".github/ci-tools/helm.json",
		".github/ci-tools/pack.json",
		".github/workflows/ci-images.yml",
		".github/workflows/cicd.yml",
		".github/workflows/reusable-docker-build.yml",
		".java-version",
		"deploy/chart/hephaestus/profiles/small.yaml",
		"deploy/chart/hephaestus/templates/_helpers.tpl",
		"deploy/chart/hephaestus/templates/migration.yaml",
		"deploy/chart/hephaestus/templates/server.yaml",
		"deploy/chart/hephaestus/values.yaml",
		"docker/docker-bake.hcl",
		"docker/postgres/Dockerfile",
		"scripts/buildpack-dependencies.ts",
		"scripts/kubernetes-chart-render-support.ts",
		"scripts/server-image-startup.ts",
		"server/application/build.gradle.kts",
		"server/application/gradle.lockfile",
		"server/application/project.toml",
		"server/application/src/main/resources/application-cds-training.yml",
		"server/gradle/libs.versions.toml",
	]) {
		assert.ok(tracked.includes(file), file);
		assert.ok(matches("server-image-platform", file), file);
	}
	for (const glob of filters["server-image-platform"] ?? []) {
		const files = tracked.filter((file) => minimatch(file, glob, { dot: true }));
		assert.ok(files.length > 0, `${glob} names no file`);
		// The job runs only for these three filters, so each file must also match one of them.
		for (const file of files) {
			assert.ok(matches("tooling", file), `${file} does not run this test`);
			assert.ok(
				["server-image", "build-config", "kubernetes"].some((name) => matches(name, file)),
				file,
			);
		}
	}
	assert.ok(
		!tracked.some((file) => file.endsWith(".java") && matches("server-image-platform", file)),
	);
});

void test("the content of a dashboard or an alert rule starts no Kubernetes leg, and the templates that load it do", () => {
	const chart = "deploy/chart/hephaestus";
	const content = tracked.filter(
		(file) =>
			file.startsWith(`${chart}/files/dashboards/`) ||
			file.startsWith(`${chart}/files/hephaestus-alerts`),
	);
	assert.ok(content.some((file) => file.endsWith("/hephaestus-alerts.yml")));
	assert.ok(content.some((file) => file.endsWith(".json")));
	for (const file of content) {
		assert.ok(!matches("kubernetes", file), file);
		// test:tooling renders the chart with these files on this leg.
		assert.ok(matches("tooling", file), file);
	}
	const templates = tracked.filter(
		(file) =>
			file.startsWith(`${chart}/templates/`) &&
			/files\/(?:dashboards|hephaestus-alerts)/u.test(readFileSync(file, "utf8")),
	);
	assert.ok(templates.length > 1);
	for (const file of [...templates, `${chart}/values.yaml`]) {
		assert.ok(matches("kubernetes", file), file);
	}
	for (const file of tracked.filter((name) => name.startsWith(`${chart}/files/`))) {
		assert.equal(matches("kubernetes", file), !content.includes(file), file);
	}
	// The values switch both off (ci-windows-selection.test.ts), and the cluster script does not switch them on.
	assert.doesNotMatch(readFileSync("scripts/kubernetes-cluster.ts", "utf8"), /observability/u);
});
