import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { test } from "node:test";

import { isMap, isSeq, parseDocument } from "yaml";

import { jobRuns, numberedIntegrationJobs } from "./ci-contract-support.ts";
import { databaseJobs } from "./lib/integration-durations.ts";
import {
	imageAttestations,
	imageManifestJob,
	resolveQueueRun,
	resolveServerBuild,
} from "./resolve-server-build.ts";

const repository = "hephaestus-build/Hephaestus";
const commit = "a".repeat(40);
const requiredJobs = [
	"Server package",
	"Server test classes",
	"Build / Generated API",
	...databaseJobs(),
	"Build / PostgreSQL drills",
	"Browser tests / Webapp",
	"Images / linux/amd64",
	"Images / linux/arm64",
	"Server tests / Unit",
	"Server tests / Architecture",
	"Server tests / Integration courses",
	"Server tests / Integration (review)",
	...numberedIntegrationJobs,
	"Security / Dependencies, secrets and policy",
	"CI Status Gate",
];
/** A successful manifest job whose attestation steps for `attested` succeeded. */
function manifests(attested: readonly string[], conclusion = "success") {
	return {
		name: imageManifestJob,
		conclusion,
		steps: attested.map((name) => ({ name, conclusion: "success" })),
	};
}
function fixture() {
	return {
		run: {
			id: 101,
			event: "merge_group",
			status: "completed",
			conclusion: "success",
			head_sha: commit,
			path: ".github/workflows/cicd.yml",
			head_branch: "gh-readonly-queue/main/pr-123-example",
			repository: { id: 7, full_name: repository },
			head_repository: { id: 7, full_name: repository },
		},
		jobs: [
			...[...requiredJobs, "Release evidence preflight"].map((name) => ({
				name,
				conclusion: "success",
			})),
			manifests([imageAttestations.server]),
		],
		artifact: {
			id: 202,
			name: "server-build-101",
			expired: false,
			digest: `sha256:${"b".repeat(64)}`,
			workflow_run: { id: 101, head_sha: commit, repository_id: 7, head_repository_id: 7 },
		},
	};
}
async function resolve(data = fixture()) {
	return resolveServerBuild(repository, commit, "main", async (path) => {
		if (path.includes("/workflows/")) {
			return { workflow_runs: [data.run] };
		}
		if (path.includes("/jobs?")) {
			assert.match(path, /filter=latest/u);
			return [{ jobs: data.jobs.slice(0, 4) }, { jobs: data.jobs.slice(4) }];
		}
		return [{ artifacts: [] }, { artifacts: [data.artifact] }];
	});
}

await test("selects the immutable artifact of an exact-commit successful release-candidate merge group", async () => {
	assert.deepEqual(await resolve(), { runId: 101, artifactId: 202 });
});

await test("the workflows name each server test and image job that a reused run must have passed", async () => {
	const ci = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
	const suites = parseDocument(await readFile(".github/workflows/ci-tests.yml", "utf8"));
	const images = parseDocument(await readFile(".github/workflows/ci-images.yml", "utf8"));
	const jobs = suites.get("jobs");
	assert.ok(isMap(jobs));
	// Only a pull request selects affected classes, so a merge group skips that job. If the resolver
	// required it, no merge-queue build could be reused.
	const affected = "server-integration-affected";
	assert.ok(jobs.has(affected));
	const current = jobs.items
		.filter(({ key }) => !String(key).startsWith("fail-fast-") && String(key) !== affected)
		.map(({ value }) => {
			assert.ok(isMap(value));
			return `${String(ci.getIn(["jobs", "Test", "name"]))} / ${String(value.get("name"))}`;
		});
	for (const arch of ["amd64", "arm64"]) {
		current.push(
			`${String(ci.getIn(["jobs", "Image-build", "name"]))} / ${String(images.getIn(["jobs", arch === "amd64" ? "build" : "build-arm64", "name"]))}`,
		);
	}
	assert.deepEqual(
		current.toSorted(),
		requiredJobs
			.filter((name) => name.startsWith("Server tests /") || name.startsWith("Images / linux/"))
			.toSorted(),
	);
});

await test("reuses an ordinary merge group without the release-only evidence job", async () => {
	const data = fixture();
	data.jobs = data.jobs.map((job) =>
		job.name === "Release evidence preflight" ? { ...job, conclusion: "skipped" } : job,
	);
	assert.deepEqual(await resolve(data), { runId: 101, artifactId: 202 });
});

await test("rejects a different commit, repository, event, workflow, branch or incomplete run", async () => {
	for (const patch of [
		{ head_sha: "c".repeat(40) },
		{ event: "pull_request" },
		{ event: "push" },
		{ status: "in_progress" },
		{ conclusion: "failure" },
		{ path: ".github/workflows/other.yml" },
		{ head_branch: "gh-readonly-queue/other/pr-123" },
		{ repository: { id: 8, full_name: "fork/Hephaestus" } },
		{ head_repository: { id: 8, full_name: "fork/Hephaestus" } },
	]) {
		const data = fixture();
		Object.assign(data.run, patch);
		assert.equal(await resolve(data), undefined, JSON.stringify(patch));
	}
});

await test("every required artifact, test, security and final verdict must succeed", async () => {
	for (const missing of requiredJobs) {
		for (const conclusion of ["skipped", "failure", "cancelled", ""]) {
			const data = fixture();
			data.jobs = data.jobs.map((job) => (job.name === missing ? { ...job, conclusion } : job));
			assert.equal(await resolve(data), undefined, `${missing}: ${conclusion}`);
		}
		const absent = fixture();
		absent.jobs = absent.jobs.filter((job) => job.name !== missing);
		assert.equal(await resolve(absent), undefined, `${missing}: absent`);
	}
});

await test("a run with another integration shard layout cannot approve reuse", async () => {
	const otherCount = numberedIntegrationJobs.length + 1;
	for (const shards of [
		["review"],
		[
			"review",
			...Array.from({ length: otherCount }, (_, index) => `${index + 1} of ${otherCount}`),
		],
	]) {
		const data = fixture();
		data.jobs = [
			...data.jobs.filter((job) => !job.name.startsWith("Server tests / Integration (")),
			...shards.map((shard) => ({
				name: `Server tests / Integration (${shard})`,
				conclusion: "success",
			})),
		];
		assert.equal(await resolve(data), undefined, shards.join(","));
	}
});

await test("rejects expired, unhashed and foreign artifacts even when the run passed", async () => {
	for (const patch of [
		{ expired: true },
		{ digest: "" },
		{ name: "server-build-100" },
		{ workflow_run: { id: 100, head_sha: commit, repository_id: 7, head_repository_id: 7 } },
		{
			workflow_run: { id: 101, head_sha: "c".repeat(40), repository_id: 7, head_repository_id: 7 },
		},
		{ workflow_run: { id: 101, head_sha: commit, repository_id: 8, head_repository_id: 7 } },
		{ workflow_run: { id: 101, head_sha: commit, repository_id: 7, head_repository_id: 8 } },
	]) {
		const data = fixture();
		Object.assign(data.artifact, patch);
		assert.equal(await resolve(data), undefined, JSON.stringify(patch));
	}
});

await test("absence falls back and malformed metadata or an unavailable API cannot approve reuse", async () => {
	assert.equal(
		await resolveServerBuild(repository, commit, "main", async () => ({ workflow_runs: [] })),
		undefined,
	);
	assert.equal(
		await resolveServerBuild(repository, commit, "main", async () => ({ workflow_runs: [{}] })),
		undefined,
	);
	await assert.rejects(
		resolveServerBuild(repository, commit, "main", async () => {
			throw new Error("unavailable");
		}),
		/unavailable/u,
	);
	const data = fixture();
	data.artifact.id = 0;
	await assert.rejects(resolve(data), /invalid identifier/u);
});

await test("main reuses immutable verified artifacts without bypassing validation or the packaging fallback", async () => {
	const workflow = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
	const steps = workflow.getIn(["jobs", "server-package", "steps"]);
	assert.ok(isSeq(steps));
	const step = (name: string) => {
		const found = steps.items.find((item) => isMap(item) && item.get("name") === name);
		assert.ok(isMap(found), `Missing package step: ${name}`);
		return found;
	};
	const lookup = step("Find the exact-commit merge-queue build");
	assert.equal(lookup.get("id"), "reuse");
	assert.equal(
		lookup.get("if"),
		"github.event_name == 'push' && github.ref == format('refs/heads/{0}', github.event.repository.default_branch)",
	);
	assert.equal(lookup.get("continue-on-error"), true);
	const download = step("Download the validated server build");
	assert.equal(download.get("uses"), "./.github/actions/download-artifact-retry");
	assert.equal(download.get("if"), "steps.reuse.outputs.artifact-id != ''");
	assert.notEqual(download.get("continue-on-error"), true);
	assert.equal(download.getIn(["with", "artifact-id"]), `\${{ steps.reuse.outputs.artifact-id }}`);
	assert.equal(download.getIn(["with", "path"]), "server");
	assert.equal(download.hasIn(["with", "name"]), false);
	assert.equal(step("Package the server").get("if"), "steps.reuse.outputs.artifact-id == ''");
	const validate = step("Validate the packaged server");
	const upload = step("Upload the packaged server");
	for (const required of [validate, upload]) {
		assert.equal(required.has("if"), false);
		assert.notEqual(required.get("continue-on-error"), true);
	}
	assert.ok(steps.items.indexOf(validate) > steps.items.indexOf(download));
	assert.ok(steps.items.indexOf(upload) > steps.items.indexOf(validate));
	assert.equal(upload.get("uses"), "./.github/actions/upload-artifact-retry");
	assert.equal(upload.hasIn(["with", "required"]), false);
	assert.equal(upload.getIn(["with", "name"]), `\${{ env.SERVER_BUILD_ARTIFACT }}`);
});

await test("a push takes no test classes from the merge group, and compiles them only for a version bump", async () => {
	const workflow = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
	const source = JSON.stringify(workflow.getIn(["jobs", "server-test-classes"]));
	assert.doesNotMatch(source, /resolve-server-build|download-artifact|steps\.reuse/u);
	// Every selection that a server change makes. The suites run on a push only for a version bump.
	const outputs = {
		should_skip: "false",
		"server-tests": "true",
		"queue-tier": "false",
		"queue-images-complete": "false",
	};
	for (const bump of ["true", "false"]) {
		const runs = (name: string) =>
			jobRuns(workflow, name, "push", {
				"detect-changes": { result: "success", outputs: { ...outputs, "version-bump": bump } },
				"server-package": { result: "success" },
				"server-test-classes": { result: bump === "true" ? "success" : "skipped" },
			});
		assert.equal(runs("server-test-classes"), bump === "true");
		assert.equal(runs("Test"), bump === "true");
	}
});

await test("a push reuses the images of the successful queue run of its exact commit", async () => {
	const lookup = async (data: { run: unknown; jobs: unknown[] } = fixture()) =>
		resolveQueueRun(repository, commit, "main", async (path) => {
			if (path.includes("/workflows/")) {
				return { workflow_runs: [data.run] };
			}
			return [{ jobs: data.jobs }];
		});
	assert.deepEqual(await lookup(), { runId: 101, images: ["server"] });
	// Its verdict covers every image job and scan, so the final gate is all it needs.
	const gateOnly = fixture();
	gateOnly.jobs = [{ name: "CI Status Gate", conclusion: "success" }];
	assert.deepEqual(await lookup(gateOnly), { runId: 101, images: [] });
	// Only the images whose index the run attested are reusable; it did not build the rest.
	const steps = [
		{ name: imageAttestations.server, conclusion: "success" },
		{ name: imageAttestations.postgres, conclusion: "skipped" },
		{ name: imageAttestations.runtime, conclusion: "success" },
	];
	const published = fixture();
	const others = published.jobs.filter((job) => job.name !== imageManifestJob);
	assert.deepEqual(
		await lookup({
			run: published.run,
			jobs: [...others, { name: imageManifestJob, conclusion: "success", steps }],
		}),
		{ runId: 101, images: ["server", "runtime"] },
	);
	// A manifest job that did not succeed published nothing reusable, whatever its steps did.
	for (const conclusion of ["failure", "cancelled", "skipped"]) {
		assert.deepEqual(
			await lookup({
				run: published.run,
				jobs: [...others, { name: imageManifestJob, conclusion, steps }],
			}),
			{ runId: 101, images: [] },
			conclusion,
		);
	}
	for (const conclusion of ["failure", "skipped", "cancelled"]) {
		const data = fixture();
		data.jobs = data.jobs.map((job) =>
			job.name === "CI Status Gate" ? { ...job, conclusion } : job,
		);
		assert.equal(await lookup(data), undefined, conclusion);
	}
	for (const patch of [
		{ head_sha: "c".repeat(40) },
		{ event: "push" },
		{ head_branch: "gh-readonly-queue/other/pr-123" },
	]) {
		const data = fixture();
		Object.assign(data.run, patch);
		assert.equal(await lookup(data), undefined, JSON.stringify(patch));
	}
	await assert.rejects(
		resolveQueueRun(repository, "HEAD", "main", async () => ({ workflow_runs: [] })),
		/exact commit/u,
	);
});

await test("the image builds receive the queue run a default-branch push resolved", async () => {
	const workflow = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
	const detect = ["jobs", "detect-changes"];
	const steps = workflow.getIn([...detect, "steps"]);
	assert.ok(isSeq(steps));
	const lookup = steps.items.find((item) => isMap(item) && item.get("id") === "queue_run");
	assert.ok(isMap(lookup));
	assert.equal(lookup.get("run"), "node scripts/resolve-queue-run.ts");
	assert.equal(lookup.get("continue-on-error"), true);
	assert.equal(
		lookup.get("if"),
		"github.event_name == 'push' && github.ref == format('refs/heads/{0}', github.event.repository.default_branch)",
	);
	assert.equal(workflow.getIn([...detect, "permissions", "actions"]), "read");
	assert.equal(
		workflow.getIn([...detect, "outputs", "queue-run"]),
		`\${{ steps.queue_run.outputs.run-id }}`,
	);
	// A run that published nothing, or no run, leaves every image to build without a reuse job.
	assert.equal(
		workflow.getIn([...detect, "outputs", "queue-images"]),
		`\${{ steps.queue_run.outputs.images || '[]' }}`,
	);
	assert.equal(
		workflow.getIn(["jobs", "Docker", "with", "reuse-run"]),
		`\${{ needs.detect-changes.outputs.queue-run }}`,
	);
	const build = parseDocument(
		await readFile(".github/workflows/reusable-docker-build.yml", "utf8"),
	);
	const images = parseDocument(await readFile(".github/workflows/ci-images.yml", "utf8"));
	assert.equal(build.getIn(["on", "workflow_call", "inputs", "reuse-run", "default"]), "");
	// The build leaves out exactly the images that the publication takes from the queue run.
	for (const [caller, called] of [
		["Image-build", images],
		["Docker", build],
	] as const) {
		assert.equal(
			workflow.getIn(["jobs", caller, "with", "reuse-images"]),
			`\${{ needs.detect-changes.outputs.queue-images }}`,
			caller,
		);
		assert.equal(called.getIn(["on", "workflow_call", "inputs", "reuse-images", "default"]), "[]");
	}
	assert.equal(
		imageManifestJob,
		`${String(workflow.getIn(["jobs", "Docker", "name"]))} / ${String(build.getIn(["jobs", "merge", "name"]))}`,
	);
	// One image list: the attestation steps the lookup reads are the images the workflow can select,
	// so `complete` cannot call a run complete that left out an image CI builds. Each listed image has
	// its input, its digest output and its attestation step.
	const names: unknown = JSON.parse(String(build.getIn(["env", "IMAGE_NAMES"])));
	assert.ok(Array.isArray(names));
	assert.deepEqual(Object.keys(imageAttestations), names);
	assert.equal(images.getIn(["env", "IMAGE_NAMES"]), build.getIn(["env", "IMAGE_NAMES"]));
	for (const name of names.map(String)) {
		for (const called of [images, build]) {
			assert.equal(called.getIn(["on", "workflow_call", "inputs", name, "type"]), "boolean", name);
		}
		assert.equal(
			build.getIn(["on", "workflow_call", "outputs", `${name}-digest`, "value"]),
			`\${{ jobs.merge.outputs.${name}-digest }}`,
		);
	}
	const mergeSteps = build.getIn(["jobs", "merge", "steps"]);
	assert.ok(isSeq(mergeSteps));
	for (const [image, step] of Object.entries(imageAttestations)) {
		const attest: unknown = mergeSteps.items.find(
			(item) => isMap(item) && item.get("name") === step,
		);
		assert.ok(isMap(attest), step);
		assert.equal(
			attest.getIn(["with", "subject-name"]),
			`\${{ inputs.registry }}/hephaestus-build/${image}`,
		);
		assert.equal(attest.get("if"), `contains(fromJSON(steps.prep.outputs.built), '${image}')`);
	}
});

await test("reuses the packaged server only from a run that published its App Server image", async () => {
	// The platform builds also succeed for a run that built only Dockerfile images.
	for (const job of [
		manifests([imageAttestations.runtime, imageAttestations.postgres]),
		manifests([imageAttestations.server], "failure"),
		manifests([]),
	]) {
		const data = fixture();
		data.jobs = [...data.jobs.filter((entry) => entry.name !== imageManifestJob), job];
		assert.equal(await resolve(data), undefined, JSON.stringify(job));
	}
	const data = fixture();
	data.jobs = data.jobs.filter((entry) => entry.name !== imageManifestJob);
	assert.equal(await resolve(data), undefined, "no manifest job");
});
