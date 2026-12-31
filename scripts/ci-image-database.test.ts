import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { test } from "node:test";

import { data, Evaluator, Lexer, Parser } from "@actions/expressions";
import { type Document, isMap, isScalar, isSeq, parseDocument, type YAMLMap } from "yaml";

import { evaluateTierOutput, namedStep, pathFilter } from "./ci-contract-support.ts";

const cicd = await readFile(".github/workflows/cicd.yml", "utf8");
const main = parseDocument(cicd);

function runs(
	job: string,
	outputs: Record<string, string>,
	results: Record<string, string> = {},
	cancelled = false,
) {
	return evaluates(["jobs", job, "if"], outputs, results, cancelled) === "true";
}

/** Evaluates the expression at `at` in cicd.yml, such as a job condition or a job input. */
function evaluates(
	at: (string | number)[],
	outputs: Record<string, string>,
	results: Record<string, string> = {},
	cancelled = false,
) {
	const condition = main.getIn(at);
	assert.ok(typeof condition === "string");
	const functions = new Map([
		[
			"cancelled",
			{ name: "cancelled", minArgs: 0, maxArgs: 0, call: () => new data.BooleanData(cancelled) },
		],
	]);
	const expression = new Parser(
		new Lexer(condition.replaceAll(/^\$\{\{\s*|\s*\}\}$/gu, "")).lex().tokens,
		["needs", "github"],
		[...functions.values()],
	).parse();
	const context: unknown = JSON.parse(
		JSON.stringify({
			github: { event_name: "pull_request" },
			needs: {
				...Object.fromEntries(
					["detect-changes", "server-package", "vulnerability-database"].map((name) => [
						name,
						{ result: results[name] ?? "success" },
					]),
				),
				// A pull request's merge-group Security scan skips.
				Security: { result: results.Security ?? "skipped" },
				"detect-changes": { result: results["detect-changes"] ?? "success", outputs },
				// Unless the case says otherwise, the build pushed every image, and the publish job signed them.
				"Image-build": {
					result: results["Image-build"] ?? "success",
					outputs: {
						"amd64-digests":
							(results["Image-build"] ?? "success") === "success"
								? '{"server":"sha256:image","runtime":"sha256:image","postgres":"sha256:image"}'
								: "",
					},
				},
				Docker: {
					result: results.Docker ?? "success",
					outputs: {
						"server-digest": (results.Docker ?? "success") === "success" ? "sha256:image" : "",
					},
				},
			},
		}),
		data.reviver,
	);
	assert.ok(context instanceof data.Dictionary);
	return new Evaluator(expression, context, functions).evaluate().coerceString();
}

void test("one advisory snapshot is selected for every image-policy consumer, not unpublished fork builds", () => {
	for (const flag of [
		"all-images",
		"server-image",
		"kubernetes",
		"runtime-image",
		"postgres-image",
		"docker-config",
	]) {
		assert.ok(
			runs("vulnerability-database", { publishable: "true", images: "true", [flag]: "true" }),
			flag,
		);
		assert.ok(
			!runs("vulnerability-database", { publishable: "false", images: "true", [flag]: "true" }),
			`unpublished ${flag}`,
		);
		assert.ok(
			!runs("vulnerability-database", { publishable: "true", images: "false", [flag]: "true" }),
			`${flag} without images`,
		);
	}
	for (const flag of ["release-preflight", "release-images"]) {
		assert.ok(runs("vulnerability-database", { publishable: "false", [flag]: "true" }), flag);
		assert.ok(
			!runs("vulnerability-database", { should_skip: "true", [flag]: "true" }),
			`duplicate ${flag}`,
		);
	}
	assert.ok(!runs("vulnerability-database", { publishable: "true", images: "true" }));
	const fork = {
		publishable: "false",
		images: "true",
		"all-images": "true",
		"any-code": "true",
		"release-images": "true",
	};
	for (const result of ["skipped", "failure", "cancelled"]) {
		// Security reads no advisory snapshot, so it does not wait for one.
		assert.ok(runs("Security", fork, { "vulnerability-database": result }), `Security: ${result}`);
		assert.equal(
			runs("upstream-images", fork, { "vulnerability-database": result }),
			result === "skipped",
			`upstream-images: ${result}`,
		);
		// The build reads no advisory snapshot, but nothing is published without a scan against one.
		assert.ok(runs("Image-build", fork, { "vulnerability-database": result }), result);
		assert.equal(
			runs("Docker", { ...fork, publishable: "true" }, { "vulnerability-database": result }),
			result === "skipped",
			`Docker: ${result}`,
		);
	}
	for (const job of ["Image-build", "Docker", "upstream-images"]) {
		const own = { ...fork, publishable: "true" };
		assert.ok(runs(job, own), job);
		assert.ok(!runs(job, own, {}, true), `${job}: cancellation`);
		assert.ok(!runs(job, own, { "detect-changes": "failure" }), `${job}: no selection`);
		// A merge group's failed Security scan stops everything that writes to the registry.
		if (job !== "upstream-images") {
			assert.ok(!runs(job, own, { Security: "failure" }), `${job}: Security`);
		}
	}
	// A fork builds, and publishes nothing.
	assert.ok(!runs("Docker", fork));
	assert.ok(runs("Image-build", { images: "true", "head-images": "true" }));
	// A pull request that needs no head images builds none; the merge group builds them.
	assert.ok(!runs("Image-build", { "any-code": "true", "all-images": "true", images: "false" }));
	// The server image needs this run's packaged JAR. The other images do not, so the
	// job still builds them when packaging failed or did not run.
	const serverImage = ["jobs", "Image-build", "with", "server"];
	const dockerfileImages = ["jobs", "Image-build", "with", "dockerfile_images"];
	assert.equal(evaluates(serverImage, fork), "true");
	for (const result of ["failure", "skipped"]) {
		assert.ok(runs("Image-build", fork, { "server-package": result }), result);
		assert.equal(evaluates(serverImage, fork, { "server-package": result }), "false", result);
		assert.equal(evaluates(dockerfileImages, fork, { "server-package": result }), "true", result);
	}
	// The server image alone, for a change no Dockerfile image reads.
	const serverOnly = { images: "true", "server-image": "true" };
	assert.ok(runs("Image-build", serverOnly));
	assert.equal(evaluates(serverImage, serverOnly), "true");
	assert.equal(evaluates(dockerfileImages, serverOnly), "false");
	assert.ok(!runs("Image-build", serverOnly, { "server-package": "skipped" }));
	// A push whose merge group published every image builds and scans nothing: no package, no
	// advisory snapshot, and the image job still re-signs and tags the reused server image.
	const reusing = { ...serverOnly, "queue-images-complete": "true" };
	assert.ok(!runs("vulnerability-database", { ...reusing, publishable: "true" }));
	assert.ok(runs("vulnerability-database", { ...serverOnly, publishable: "true" }));
	const packaged = { "any-code": "true", "server-tests": "true" };
	assert.ok(runs("server-package", packaged));
	assert.ok(!runs("server-package", { ...packaged, "queue-images-complete": "true" }));
	const reused = { ...reusing, publishable: "true", "queue-images": '["server"]' };
	const reuse = { "server-package": "skipped", "Image-build": "skipped" };
	const published = ["jobs", "Docker", "with", "server"];
	assert.ok(runs("Docker", reused, reuse));
	assert.equal(evaluates(published, reused, reuse), "true");
	assert.equal(evaluates(["jobs", "Docker", "with", "runtime"], reused, reuse), "false");
	assert.equal(
		evaluates(published, reused, { ...reuse, "server-package": "failure" }),
		"false",
		"a failed package leaves the reused server image out",
	);
	// A skipped build publishes only what a merge group built.
	assert.ok(!runs("Docker", { ...reused, "queue-images": "[]" }, reuse));
	for (const result of ["failure", "cancelled"]) {
		assert.ok(!runs("Docker", reused, { "Image-build": result }), result);
	}
	// `resolve-queue-run.ts` decides completeness from its own image list; a version bump runs the
	// suites and the release checks, which need both.
	assert.equal(
		main.getIn(["jobs", "detect-changes", "outputs", "queue-images-complete"]),
		`\${{ steps.queue_run.outputs.complete == 'true' && steps.version_bump.outputs.changed != 'true' }}`,
	);
	assert.ok(runs("Release-preflight", { "release-preflight": "true" }));
	assert.ok(!runs("Release-preflight", { "release-preflight": "false" }));
	assert.ok(
		!runs(
			"Release-preflight",
			{ "release-preflight": "true" },
			{ "vulnerability-database": "failure" },
		),
	);
	for (const prerequisite of ["Docker"]) {
		assert.ok(
			!runs("Release-preflight", { "release-preflight": "true" }, { [prerequisite]: "failure" }),
		);
		assert.ok(
			!runs("Release-preflight", { "release-preflight": "true" }, { [prerequisite]: "skipped" }),
		);
	}
});

void test("every CI image scan receives the producer's immutable artifact ID across reusable workflows", async () => {
	for (const job of ["Docker", "upstream-images"]) {
		if (job !== "upstream-images") {
			assert.equal(
				main.getIn(["jobs", job, "with", "database-artifact"]),
				`\${{ needs.vulnerability-database.outputs.artifact-id }}`,
			);
		}
		const needs = main.getIn(["jobs", job, "needs"]);
		assert.ok(isSeq(needs));
		assert.ok(
			needs.items.some((item) => isScalar(item) && item.value === "vulnerability-database"),
		);
	}
	for (const job of ["upstream-images", "Release-preflight"]) {
		const steps = main.getIn(["jobs", job, "steps"]);
		assert.ok(isSeq(steps));
		const restore = steps.items.find(
			(step) => isMap(step) && step.get("uses") === "./.github/actions/download-trivy-db",
		);
		assert.ok(isMap(restore));
		assert.equal(
			restore.getIn(["with", "database-artifact"]),
			`\${{ needs.vulnerability-database.outputs.artifact-id }}`,
		);
	}
	for (const name of ["reusable-docker-build.yml"]) {
		const workflow = parseDocument(await readFile(`.github/workflows/${name}`, "utf8"));
		assert.equal(
			workflow.getIn(["on", "workflow_call", "inputs", "database-artifact", "required"]),
			true,
		);
		assert.equal(
			workflow.getIn(["on", "workflow_call", "inputs", "database-artifact", "default"]),
			undefined,
		);

		{
			const steps = workflow.getIn(["jobs", "scan", "steps"]);
			assert.ok(isSeq(steps));
			const restore = steps.items.find(
				(step) => isMap(step) && step.get("uses") === "./.github/actions/download-trivy-db",
			);
			assert.ok(isMap(restore));
			assert.equal(
				restore.getIn(["with", "database-artifact"]),
				`\${{ inputs.database-artifact }}`,
			);
		}
	}
	const preflight = main.getIn(["jobs", "Release-preflight", "steps"]);
	assert.ok(isSeq(preflight));
	const restore = preflight.items.find(
		(step) => isMap(step) && step.get("uses") === "./.github/actions/download-trivy-db",
	);
	assert.ok(isMap(restore));
	assert.equal(
		restore.getIn(["with", "max-age-hours"]),
		`\${{ needs.detect-changes.outputs.advisory-database == 'newest' && '48' || '' }}`,
	);
	assert.equal(restore.getIn(["with", "java-db"]), "true");
});

/** Each job that installs Grype, with the database that the workflow selects for it. */
function grypeDatabases(workflow: Document) {
	const jobs = workflow.get("jobs");
	assert.ok(isMap(jobs));
	return jobs.items.flatMap(({ key, value }) => {
		const steps = isMap(value) ? value.get("steps") : undefined;
		return (isSeq(steps) ? steps.items : [])
			.filter(isMap)
			.filter(
				(step) =>
					step.get("uses") === "./.github/actions/setup-release-security-tools" &&
					step.getIn(["with", "install-syft"]) !== "false",
			)
			.map((step) => ({ job: String(key), database: step.getIn(["with", "grype-database"]) }));
	});
}

void test("a change is judged against its committed advisory snapshot, and a release against the newest database", async () => {
	const output = main.getIn(["jobs", "detect-changes", "outputs", "advisory-database"]);
	assert.ok(typeof output === "string");
	for (const [event, releaseCandidate, expected] of [
		["pull_request", "false", "pinned"],
		["merge_group", "false", "pinned"],
		["pull_request", "true", "newest"],
		["merge_group", "true", "newest"],
		["push", "false", "newest"],
		["push", "true", "newest"],
		["workflow_dispatch", "false", "newest"],
	] as const) {
		assert.equal(
			evaluateTierOutput(output, event, { releaseCandidate }),
			expected,
			`${event} release-candidate=${releaseCandidate}`,
		);
	}
	// The Java runtime scan reads Grype's database of the same snapshot.
	const selected = `\${{ needs.detect-changes.outputs.advisory-database }}`;
	assert.deepEqual(grypeDatabases(main), [
		{ job: "upstream-images", database: selected },
		{ job: "Release-preflight", database: selected },
	]);
	assert.equal(main.getIn(["jobs", "Docker", "with", "advisory-database"]), selected);
	const images = parseDocument(
		await readFile(".github/workflows/reusable-docker-build.yml", "utf8"),
	);
	// The scan of the images imports the same database itself, beside the other download.
	assert.deepEqual(grypeDatabases(images), [{ job: "scan", database: "separate" }]);
	const separate = namedStep(images, ["jobs", "scan"], "Download the scan databases");
	const steps = images.getIn(["jobs", "scan", "steps"]);
	assert.ok(isSeq(steps));
	const at = (matches: (step: YAMLMap) => boolean) =>
		steps.items.findIndex((step) => isMap(step) && matches(step));
	const join = at((step) => step.get("wait-all") === true);
	const start = at((step) => step === separate);
	// Grype comes from the tools action, and the scan reads the database after the join.
	assert.ok(
		at((step) => String(step.get("uses")).endsWith("setup-release-security-tools")) < start,
	);
	assert.ok(start < join);
	assert.ok(join < at((step) => step.get("name") === "Enforce the release vulnerability policy"));
	// `continue-on-error` on either would accept a failed download.
	assert.deepEqual(images.getIn(["jobs", "scan", "steps", join, "continue-on-error"]), undefined);
	assert.equal(separate.get("continue-on-error"), undefined);
	assert.equal(separate.get("run"), "node scripts/download-scan-databases.ts");
	assert.equal(separate.getIn(["env", "ADVISORY_DATABASE"]), `\${{ inputs.advisory-database }}`);
	const producer = main.getIn(["jobs", "vulnerability-database", "steps"]);
	assert.ok(isSeq(producer));
	const download = producer.items.find((step) => isMap(step) && step.get("id") === "database");
	assert.ok(isMap(download));
	assert.equal(
		download.getIn(["with", "database"]),
		`\${{ needs.detect-changes.outputs.advisory-database }}`,
	);
	assert.equal(
		main.getIn(["jobs", "Security", "with", "advisory-database"]),
		`\${{ needs.detect-changes.outputs.advisory-database }}`,
	);
	const scan = parseDocument(await readFile(".github/workflows/ci-security-scan.yml", "utf8"));
	const scanSteps = scan.getIn(["jobs", "security-scan", "steps"]);
	assert.ok(isSeq(scanSteps));
	const scanDownload = scanSteps.items.find(
		(step) => isMap(step) && step.get("uses") === "./.github/actions/download-trivy-db",
	);
	assert.ok(isMap(scanDownload));
	assert.equal(scanDownload.getIn(["with", "database"]), `\${{ inputs.advisory-database }}`);
	assert.equal(
		scan.getIn(["on", "workflow_call", "inputs", "advisory-database", "default"]),
		"newest",
	);
	// The preflight rehearses the release's freshness bound only where it reads the newest database.
	for (const [database, expected] of [
		["newest", "48"],
		["pinned", ""],
	] as const) {
		assert.equal(
			evaluates(
				["jobs", "Release-preflight", "steps", preflightDownload(), "with", "max-age-hours"],
				{
					"advisory-database": database,
				},
			),
			expected,
		);
	}
});

void test("a new advisory snapshot judges the whole tree and the pinned upstream images before it merges", () => {
	// ci-image-set.test.ts owns the images that this repository builds.
	for (const filter of ["release-images", "security-config", "advisory-snapshot"]) {
		assert.match(
			pathFilter(cicd, filter),
			/^\s+- 'security\/advisory-database\.json'$/mu,
			`${filter} must select the snapshot`,
		);
	}
	for (const [snapshot, expected] of [
		["true", "true"],
		["false", "false"],
	] as const) {
		assert.equal(
			evaluates(["jobs", "Security", "with", "whole-tree"], {
				"advisory-snapshot": snapshot,
				"release-candidate": "false",
			}),
			expected,
		);
	}
});

function preflightDownload(): number {
	const steps = main.getIn(["jobs", "Release-preflight", "steps"]);
	assert.ok(isSeq(steps));
	const index = steps.items.findIndex(
		(step) => isMap(step) && step.get("uses") === "./.github/actions/download-trivy-db",
	);
	assert.ok(index !== -1);
	return index;
}

void test("snapshot identity comes from the producer, not the consumer attempt, and its verdict is required", () => {
	const producer = main.getIn(["jobs", "vulnerability-database", "steps"]);
	assert.ok(isSeq(producer));
	const upload = producer.items.find((step) => isMap(step) && step.get("id") === "snapshot");
	assert.ok(isMap(upload));
	// Required by default: the image scans read this snapshot. A retry replaces only an attempt that failed.
	assert.equal(upload.get("uses"), "./.github/actions/upload-artifact-retry");
	assert.equal(upload.getIn(["with", "required"]), undefined);
	assert.equal(
		upload.getIn(["with", "name"]),
		`trivy-db-\${{ github.run_id }}-\${{ github.run_attempt }}`,
	);
	assert.equal(upload.getIn(["with", "overwrite"]), undefined);
	assert.equal(upload.getIn(["with", "path"]), `\${{ steps.database.outputs.database-directory }}`);
	assert.equal(upload.getIn(["with", "if-no-files-found"]), "error");
	assert.equal(upload.getIn(["with", "retention-days"]), 1);
	assert.equal(
		main.getIn(["jobs", "vulnerability-database", "outputs", "artifact-id"]),
		`\${{ steps.snapshot.outputs.artifact-id }}`,
	);
	const needs = main.getIn(["jobs", "all-ci-passed", "needs"]);
	assert.ok(isSeq(needs));
	assert.ok(needs.items.some((item) => isScalar(item) && item.value === "vulnerability-database"));
});
