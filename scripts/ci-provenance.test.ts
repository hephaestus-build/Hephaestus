import assert from "node:assert/strict";
import { spawnSync, type SpawnSyncReturns } from "node:child_process";
import { existsSync } from "node:fs";
import { chmod, mkdir, mkdtemp, readFile, readdir, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { isMap, isSeq, parseDocument as parseYamlDocument } from "yaml";

import { asArray, asRecord } from "./lib/json.ts";

void test("image provenance can persist storage records through every reusable-workflow caller", async () => {
	const callers = {
		"cicd.yml": ["Docker"],
		"reusable-docker-build.yml": ["merge"],
	};
	for (const [file, jobs] of Object.entries(callers)) {
		const workflow = parseDocument(await readFile(`.github/workflows/${file}`, "utf8"));
		const permissions = workflow.get("permissions");
		assert.ok(isMap(permissions));
		assert.deepEqual(permissions.toJSON(), {});
		for (const job of jobs) {
			for (const permission of ["id-token", "attestations", "artifact-metadata"]) {
				assert.equal(
					workflow.getIn(["jobs", job, "permissions", permission]),
					"write",
					`${file}: ${job}: ${permission}`,
				);
			}
		}
		if (file !== "reusable-docker-build.yml") {
			continue;
		}
		// A platform build only pushes by digest; the merge job alone signs and attests.
		// It reads Actions to download the packaged server and the advisory database of its run.
		const build = workflow.getIn(["jobs", "build", "permissions"]);
		assert.ok(isMap(build));
		assert.deepEqual(build.toJSON(), { contents: "read", actions: "read", packages: "write" });
		for (const job of jobs) {
			const steps = workflow.getIn(["jobs", job, "steps"]);
			assert.ok(isSeq(steps));
			// One attestation per image: the action pushes one registry attestation per call.
			const all = asArray(steps.toJSON(), "steps").map((step) => asRecord(step, "step"));
			const order = all.map((step) => String(step.name));
			const attestations = all.filter((step) => String(step.name).startsWith("Attest the "));
			assert.deepEqual(
				attestations.map((step) => step.name),
				["server", "agent", "postgres"].map((name) => `Attest the ${name} image`),
			);
			for (const attestation of attestations) {
				assert.match(String(attestation.uses), /^actions\/attest@[a-f0-9]{40}$/u);
				const inputs = asRecord(attestation.with, "attestation inputs");
				assert.equal(inputs["push-to-registry"], true);
				assert.notEqual(inputs["create-storage-record"], false);
				const name = String(attestation.name).slice("Attest the ".length, -" image".length);
				assert.equal(inputs["subject-name"], `\${{ inputs.registry }}/hephaestus-build/${name}`);
				assert.equal(inputs["subject-digest"], `\${{ steps.digest.outputs.${name} }}`);
				// GHCR can refuse one upload with a transient 403, which the action's client does not
				// retry. One retry, after the shared wait, attests the same subject the same way.
				assert.equal(attestation.id, `attest-${name}`);
				assert.equal(attestation["continue-on-error"], true);
				const retry = all.find((step) => step.name === `Retry the ${name} attestation`);
				assert.ok(retry, name);
				assert.equal(retry.if, `steps.attest-${name}.outcome == 'failure'`);
				assert.equal(retry["continue-on-error"], undefined);
				assert.equal(retry.uses, attestation.uses);
				assert.deepEqual(retry.with, attestation.with);
				const waitName = "Wait before retrying a failed attestation";
				assert.ok(order.indexOf(String(attestation.name)) < order.indexOf(waitName), name);
				assert.ok(order.indexOf(waitName) < order.indexOf(String(retry.name)), name);
				const wait = asRecord(
					all.find((step) => step.name === waitName),
					"wait step",
				);
				assert.ok(String(wait.if).includes(`steps.attest-${name}.outcome == 'failure'`), name);
			}
		}
	}
});

void test("artifact checks have no registry publishing permissions", async () => {
	const workflow = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
	const permissions = workflow.getIn(["jobs", "Build", "permissions"]);
	assert.ok(isMap(permissions));
	// The stage's cancel job lives in cicd.yml, so this call can only read Actions: it downloads the packaged server.
	assert.deepEqual(permissions.toJSON(), {
		contents: "read",
		actions: "read",
		packages: "read",
	});
});

void test("signing and publication jobs do not restore tool cache archives", async () => {
	const action = parseDocument(await readFile(".github/actions/setup-cosign/action.yml", "utf8"));
	const steps = action.getIn(["runs", "steps"]);
	assert.ok(isSeq(steps));
	const tools = steps.items.filter(
		(step) => isMap(step) && String(step.get("uses")).includes("/.github/actions/setup-ci-tool@"),
	);
	assert.equal(tools.length, 5);
	for (const step of tools) {
		assert.ok(isMap(step));
		assert.equal(step.getIn(["with", "cache"]), "false");
	}
	const resolver = parseDocument(
		await readFile(".github/actions/setup-ci-tool/action.yml", "utf8"),
	);
	const sources = resolver.getIn(["runs", "steps"]);
	assert.ok(isSeq(sources));
	for (const step of sources.items) {
		if (isMap(step) && String(step.get("uses")).startsWith("actions/cache/")) {
			assert.match(String(step.get("if")), /^inputs\.cache == 'true'/u);
		}
	}
	for (const file of await readdir(".github/workflows")) {
		if (!file.endsWith(".yml")) {
			continue;
		}
		const workflow = parseDocument(await readFile(`.github/workflows/${file}`, "utf8"));
		const jobs = workflow.get("jobs");
		assert.ok(isMap(jobs));
		for (const pair of jobs.items) {
			const job = pair.value;
			if (
				!isMap(job) ||
				!["contents", "packages", "id-token", "attestations"].some(
					(scope) => job.getIn(["permissions", scope]) === "write",
				)
			) {
				continue;
			}
			const jobSteps = job.get("steps");
			if (!isSeq(jobSteps)) {
				continue;
			}
			for (const step of jobSteps.items) {
				if (
					!isMap(step) ||
					!/^\.\/\.github\/actions\/setup-(?:ci-tool|helm|release-security-tools|kubernetes-tools)$/u.test(
						String(step.get("uses")),
					)
				) {
					continue;
				}
				assert.equal(
					step.getIn(["with", "cache"]),
					"false",
					`${file}: ${String(pair.key)}: publishing jobs must not extract cache archives`,
				);
			}
		}
	}
});

/** Expand native YAML aliases before inspecting a worker's steps. */
function parseDocument(source: string) {
	return parseYamlDocument(JSON.stringify(parseYamlDocument(source).toJS({ maxAliasCount: -1 })));
}

const repository = "hephaestus-build/Hephaestus";
const owner = "hephaestus-build";
const digest = `sha256:${"a".repeat(64)}`;
const image = `ghcr.io/${owner}/agent`;
const immutable = `${image}@${digest}`;
const verificationSites = [
	{ file: "reusable-docker-build.yml", job: "merge", step: "Verify signatures + attestations" },
	{
		file: "reusable-docker-build.yml",
		job: "tag-unchanged-images",
		step: "Verify and tag unchanged images",
	},
];

/** The status the script must end with when a fixture tool rejects the image, by failing tool. */
const exitCodes = { none: 0, signature: 7, attestation: 9 };

// These are Linux publishing jobs. Execute their actual shell bodies with tool-boundary fixtures
// so different quoting or function control flow cannot silently weaken one verification site.
for (const site of verificationSites) {
	const failures =
		site.job === "tag-unchanged-images"
			? exitCodes
			: {
					...exitCodes,
					publication: 11,
					changedDigest: 1,
					noCommit: 1,
				};
	for (const [failure, exitCode] of Object.entries(failures)) {
		void test(
			`${site.job}: ${failure === "none" ? "success" : `${failure} rejection`} preserves immutable-image verification`,
			{ skip: process.platform === "win32" },
			async (t) => {
				const workflow = parseDocument(await readFile(`.github/workflows/${site.file}`, "utf8"));
				const steps = workflow.getIn(["jobs", site.job, "steps"]);
				assert.ok(isSeq(steps));
				const step: unknown = steps.items.find(
					(item) => isMap(item) && item.get("name") === site.step,
				);
				assert.ok(isMap(step));
				if (site.job === "tag-unchanged-images") {
					assert.equal(step.getIn(["env", "REPOSITORY"]), `\${{ github.repository }}`);
					assert.equal(step.getIn(["env", "REPOSITORY_OWNER"]), `\${{ github.repository_owner }}`);
					assert.equal(step.getIn(["env", "ALIAS_BASE"]), `\${{ inputs.alias_base }}`);
				} else {
					assert.equal(step.getIn(["env", "DIGESTS"]), `\${{ toJSON(steps.digest.outputs) }}`);
				}
				const publication: unknown = steps.items.find(
					(item) => isMap(item) && item.get("name") === "Publish verified image tags",
				);
				if (site.job !== "tag-unchanged-images") {
					assert.ok(isMap(publication));
					assert.ok(steps.items.indexOf(publication) > steps.items.indexOf(step));
					assert.equal(publication.getIn(["env", "DIGESTS"]), step.getIn(["env", "DIGESTS"]));
				}
				const script = (
					String(step.get("run")) + (isMap(publication) ? String(publication.get("run")) : "")
				)
					.replaceAll(`\${{ github.repository }}`, repository)
					.replaceAll(`\${{ github.repository_owner }}`, owner);
				assert.ok(!script.includes(`\${{`));
				const directory = await mkdtemp(path.join(tmpdir(), "image-verification-"));
				t.after(async () => rm(directory, { recursive: true, force: true }));
				const log = path.join(directory, "calls");
				await writeFile(log, "");
				for (const tool of ["cosign", "gh", "docker"]) {
					const file = path.join(directory, tool);
					await writeFile(
						file,
						`#!/usr/bin/env node
const fs = require('node:fs');
const tool = require('node:path').basename(process.argv[1]);
const args = process.argv.slice(2);
fs.appendFileSync(process.env.CALL_LOG, JSON.stringify([tool, ...args]) + '\\n');
if (tool === 'cosign' && args[0] === 'verify' && process.env.FAILURE === 'signature') process.exit(7);
if (tool === 'gh' && process.env.FAILURE === 'attestation') process.exit(9);
if (tool === 'docker' && args.includes('create')) {
  if (process.env.FAILURE === 'publication') process.exit(11);
  const index = args.indexOf('--metadata-file');
  if (index !== -1) fs.writeFileSync(args[index + 1], JSON.stringify({
    'containerimage.descriptor': { digest: process.env.FAILURE === 'changedDigest' ? 'sha256:' + 'd'.repeat(64) : process.env.DIGEST }
  }));
}
if (tool === 'docker' && args.includes('inspect')) process.stdout.write(process.env.DIGEST);
`,
					);
					await chmod(file, 0o755);
				}
				const result = spawnSync("bash", ["-e", "-c", script], {
					encoding: "utf8",
					env: {
						...process.env,
						PATH: `${directory}${path.delimiter}${process.env.PATH ?? ""}`,
						CALL_LOG: log,
						FAILURE: failure,
						DIGEST: digest,
						RUNNER_TEMP: directory,
						// Not a push, so the publication reads no branch head from the network.
						GITHUB_EVENT_NAME: "merge_group",
						EVENT_IMAGE_TAGS: "\n\npr-42\n",
						IMAGE_COMMIT: failure === "noCommit" ? "" : "c".repeat(40),
						IMAGES: JSON.stringify(["agent"]),
						DIGESTS: JSON.stringify({ agent: digest }),
						INPUTS_REGISTRY: "ghcr.io",
						REPOSITORY: repository,
						REPOSITORY_OWNER: owner,
						ALIAS_BASE: "b".repeat(40),
						HEAD_SHA: "c".repeat(40),
						PR_NUMBER: "42",
						APPLICATION_SERVER_CHANGED: "true",
						AGENT_IMAGES_CHANGED: "false",
						POSTGRES_IMAGE_CHANGED: "true",
					},
				});
				const recorded = await readFile(log, "utf8");
				const calls = recorded.trim().split("\n");
				const expected = [];
				if (site.job === "tag-unchanged-images") {
					expected.push([
						"docker",
						"buildx",
						"imagetools",
						"inspect",
						"--format",
						"{{.Manifest.Digest}}",
						`${image}:${"b".repeat(40)}`,
					]);
				}
				expected.push([
					"cosign",
					"verify",
					immutable,
					"--certificate-identity-regexp",
					`^https://github\\.com/${repository}/\\.github/workflows/reusable-docker-build\\.yml@`,
					"--certificate-oidc-issuer",
					"https://token.actions.githubusercontent.com",
					"--certificate-github-workflow-repository",
					repository,
				]);
				if (failure !== "signature") {
					expected.push([
						"gh",
						"attestation",
						"verify",
						`oci://${immutable}`,
						"--bundle-from-oci",
						"--owner",
						owner,
					]);
				}
				if (
					site.job !== "tag-unchanged-images" &&
					failure !== "signature" &&
					failure !== "attestation" &&
					failure !== "noCommit"
				) {
					expected.push([
						"docker",
						"buildx",
						"imagetools",
						"create",
						"--prefer-index=false",
						"--tag",
						`${image}:pr-42`,
						"--tag",
						`${image}:${"c".repeat(40)}`,
						"--metadata-file",
						path.join(directory, "published-agent.json"),
						immutable,
					]);
				}
				if (failure === "none" && site.job === "tag-unchanged-images") {
					expected.push([
						"docker",
						"buildx",
						"imagetools",
						"create",
						"--tag",
						`${image}:${"c".repeat(40)}`,
						"--tag",
						`${image}:pr-42`,
						immutable,
					]);
				}
				assert.deepEqual(
					calls,
					expected.map((args) => JSON.stringify(args)),
				);
				assert.equal(result.status, exitCode, result.stderr);
			},
		);
	}
}

void test("registry-only merge and alias jobs remain checkout-free and signing keeps its workflow identity", async () => {
	for (const site of verificationSites) {
		const workflow = parseDocument(await readFile(`.github/workflows/${site.file}`, "utf8"));
		const steps = workflow.getIn(["jobs", site.job, "steps"]);
		assert.ok(isSeq(steps));
		for (const step of steps.items) {
			if (isMap(step)) {
				assert.doesNotMatch(String(step.get("uses")), /actions\/checkout@|^\.\//u);
			}
		}
	}
	const workflow = parseDocument(
		await readFile(".github/workflows/reusable-docker-build.yml", "utf8"),
	);
	const steps = workflow.getIn(["jobs", "merge", "steps"]);
	assert.ok(isSeq(steps));
	const sign: unknown = steps.items.find(
		(item) => isMap(item) && item.get("name") === "Sign images with cosign",
	);
	assert.ok(isMap(sign));
	// --recursive signs each platform leaf as well as the index.
	assert.match(String(sign.get("run")), /cosign sign --yes --recursive/u);
});

void test(
	"a signature that fails twice is retried, and one that fails three times fails the job",
	{ skip: process.platform === "win32" },
	async (t) => {
		const workflow = parseDocument(
			await readFile(".github/workflows/reusable-docker-build.yml", "utf8"),
		);
		const steps = workflow.getIn(["jobs", "merge", "steps"]);
		assert.ok(isSeq(steps));
		const sign: unknown = steps.items.find(
			(item) => isMap(item) && item.get("name") === "Sign images with cosign",
		);
		assert.ok(isMap(sign));
		const directory = await mkdtemp(path.join(tmpdir(), "sign-retry-"));
		t.after(async () => rm(directory, { recursive: true, force: true }));
		const log = path.join(directory, "calls");
		// `cosign` fails until it has been called FAILURES times; `sleep` returns at once.
		await writeFile(
			path.join(directory, "cosign"),
			`#!/usr/bin/env node
const fs = require('node:fs');
fs.appendFileSync(process.env.CALL_LOG, process.argv.slice(2).join(' ') + '\\n');
const calls = fs.readFileSync(process.env.CALL_LOG, 'utf8').trim().split('\\n').length;
process.exit(calls <= Number(process.env.FAILURES) ? 1 : 0);
`,
		);
		await writeFile(path.join(directory, "sleep"), "#!/bin/sh\n");
		await chmod(path.join(directory, "cosign"), 0o755);
		await chmod(path.join(directory, "sleep"), 0o755);
		for (const [failures, status, calls] of [
			[0, 0, 1],
			[2, 0, 3],
			[3, 1, 3],
		] as const) {
			await writeFile(log, "");
			const result: SpawnSyncReturns<string> = spawnSync(
				"bash",
				["-e", "-c", String(sign.get("run"))],
				{
					encoding: "utf8",
					env: {
						...process.env,
						PATH: `${directory}${path.delimiter}${process.env.PATH ?? ""}`,
						CALL_LOG: log,
						FAILURES: String(failures),
						IMAGES: JSON.stringify(["agent"]),
						DIGESTS: JSON.stringify({ agent: digest }),
						INPUTS_REGISTRY: "ghcr.io",
						RUNNER_TEMP: directory,
					},
				},
			);
			assert.equal(result.status, status, `${failures} failures: ${result.stderr}`);
			const recorded = await readFile(log, "utf8");
			assert.equal(recorded.trim().split("\n").length, calls, `${failures} failures`);
		}
	},
);

void test(
	"one image whose signature or verification fails is named and fails the job, whichever image it is",
	{ skip: process.platform === "win32" },
	async (t) => {
		const workflow = parseDocument(
			await readFile(".github/workflows/reusable-docker-build.yml", "utf8"),
		);
		const steps = workflow.getIn(["jobs", "merge", "steps"]);
		assert.ok(isSeq(steps));
		const directory = await mkdtemp(path.join(tmpdir(), "parallel-images-"));
		t.after(async () => rm(directory, { recursive: true, force: true }));
		// FAILED_TOOL fails for the image in FAILED_IMAGE only, and the others take longer.
		for (const tool of ["cosign", "gh"]) {
			await writeFile(
				path.join(directory, tool),
				`#!/bin/bash
case "\${0##*/} $*" in "$FAILED_TOOL "*"/$FAILED_IMAGE@"*) exit 1 ;; esac
/bin/sleep 0.2
`,
			);
			await chmod(path.join(directory, tool), 0o755);
		}
		await writeFile(path.join(directory, "sleep"), "#!/bin/sh\n");
		await chmod(path.join(directory, "sleep"), 0o755);
		const images = ["server", "agent", "postgres"];
		const unverified = (subject: string) =>
			`::error::The signature or attestation of image ${images.indexOf(subject) + 1} of`;
		for (const [name, tool, message] of [
			[
				"Sign images with cosign",
				"cosign",
				(subject: string) => `::error::Signing ${subject} failed`,
			],
			["Verify signatures + attestations", "cosign", unverified],
			["Verify signatures + attestations", "gh", unverified],
		] as const) {
			const found: unknown = steps.items.find((item) => isMap(item) && item.get("name") === name);
			assert.ok(isMap(found), name);
			const script = String(found.get("run"))
				.replaceAll(`\${{ github.repository }}`, repository)
				.replaceAll(`\${{ github.repository_owner }}`, owner);
			for (const failed of ["none", ...images]) {
				const result = spawnSync("bash", ["-e", "-c", script], {
					encoding: "utf8",
					env: {
						...process.env,
						PATH: `${directory}${path.delimiter}${process.env.PATH ?? ""}`,
						FAILED_TOOL: tool,
						FAILED_IMAGE: failed,
						IMAGES: JSON.stringify(images),
						DIGESTS: JSON.stringify(Object.fromEntries(images.map((entry) => [entry, digest]))),
						INPUTS_REGISTRY: "ghcr.io",
						RUNNER_TEMP: directory,
					},
				});
				assert.equal(
					result.status === 0,
					failed === "none",
					`${name}, ${tool} ${failed}: ${result.stderr}`,
				);
				const errors = result.stdout.split("\n").filter((line) => line.startsWith("::error::"));
				assert.deepEqual(
					errors.map((line) => line.slice(0, message(failed).length)),
					failed === "none" ? [] : [message(failed)],
					result.stdout,
				);
			}
		}
	},
);

/** Every step of a workflow or an action that runs a script, with the file and the name of the step. */
async function scriptSteps(): Promise<{ label: string; run: string }[]> {
	const entries = await readdir(".github", { recursive: true, withFileTypes: true });
	const files = entries
		.filter((entry) => entry.isFile() && /\.ya?ml$/u.test(entry.name))
		.map((entry) => path.join(entry.parentPath, entry.name));
	const found: { label: string; run: string }[] = [];
	const visit = (file: string, value: unknown) => {
		if (typeof value !== "object" || value === null) {
			return;
		}
		if ("run" in value && typeof value.run === "string") {
			const name = "name" in value ? String(value.name) : "a step without a name";
			found.push({ label: `${path.basename(file)}: ${name}`, run: value.run });
		}
		for (const child of Object.values(value)) {
			visit(file, child);
		}
	};
	for (const file of files) {
		visit(file, parseDocument(await readFile(file, "utf8")).toJSON());
	}
	return found;
}

// cosign and gh read each trust metadata file back after they write it, and fail when another process wrote a
// different version in between. The files sit in the home folder unless TUF_ROOT and XDG_CACHE_HOME name another one.
void test(
	"processes that verify or sign at the same time share no trust cache",
	{ skip: process.platform === "win32" },
	async (t) => {
		const steps = await scriptSteps();
		const concurrent = steps.filter(
			({ run }) =>
				/\bcosign (?:sign|verify|attest)|\bgh attestation/u.test(run) &&
				/(?<![&>|])&(?![&>\w=])|\bxargs\b.*(?:-P|--max-procs)|\bparallel\b|\bcoproc\b/u.test(
					run.replaceAll(/^\s*#.*$/gmu, ""),
				),
		);
		// A step that joins them has to join this test.
		assert.deepEqual(
			concurrent.map(({ label }) => label),
			[
				"reusable-docker-build.yml: Sign images with cosign",
				"reusable-docker-build.yml: Verify signatures + attestations",
			],
		);
		const directory = await mkdtemp(path.join(tmpdir(), "trust-cache-"));
		t.after(async () => rm(directory, { recursive: true, force: true }));
		const log = path.join(directory, "caches");
		for (const [tool, cache] of [
			["cosign", `\${TUF_ROOT:-$HOME/.sigstore/root}`],
			["gh", `\${XDG_CACHE_HOME:-$HOME/.cache}/gh`],
		] as const) {
			await writeFile(
				path.join(directory, tool),
				`#!/bin/sh\nprintf '%s\\n' "${tool} ${cache}" >> "$CACHE_LOG"\n`,
			);
			await chmod(path.join(directory, tool), 0o755);
		}
		const images = ["server", "agent", "postgres"];
		for (const { label, run } of concurrent) {
			await writeFile(log, "");
			const script = run
				.replaceAll(`\${{ github.repository }}`, repository)
				.replaceAll(`\${{ github.repository_owner }}`, owner);
			const result = spawnSync("bash", ["-e", "-c", script], {
				encoding: "utf8",
				env: {
					...process.env,
					PATH: `${directory}${path.delimiter}${process.env.PATH ?? ""}`,
					CACHE_LOG: log,
					IMAGES: JSON.stringify(images),
					DIGESTS: JSON.stringify(Object.fromEntries(images.map((entry) => [entry, digest]))),
					INPUTS_REGISTRY: "ghcr.io",
					RUNNER_TEMP: directory,
				},
			});
			assert.equal(result.status, 0, `${label}: ${result.stderr}`);
			const recorded = await readFile(log, "utf8");
			const caches = recorded.trim().split("\n");
			assert.equal(caches.length % images.length, 0, `${label}: ${caches.join(", ")}`);
			assert.ok(caches.length > 0);
			assert.equal(new Set(caches).size, caches.length, `${label}: ${caches.join(", ")}`);
			for (const cache of caches) {
				assert.ok(cache.includes(` ${directory}${path.sep}`), `${label}: ${cache}`);
			}
		}
	},
);

for (const [captured, reused] of [
	[digest, ""],
	["invalid", ""],
	[null, ""],
	[null, digest],
	["invalid", digest],
	[digest, "invalid"],
] as const) {
	const valid = (reused || captured) === digest;
	void test(`${reused === "" ? "merged" : "reused"} ${valid ? "valid" : "invalid or missing"} publication subject`, async (t) => {
		const workflow = parseDocument(
			await readFile(".github/workflows/reusable-docker-build.yml", "utf8"),
		);
		const steps = workflow.getIn(["jobs", "merge", "steps"]);
		assert.ok(isSeq(steps));
		const capture: unknown = steps.items.find(
			(item) => isMap(item) && item.get("name") === "Capture manifest digests",
		);
		assert.ok(isMap(capture));
		const directory = await mkdtemp(path.join(tmpdir(), "publication-subject-"));
		t.after(async () => rm(directory, { recursive: true, force: true }));
		const output = path.join(directory, "output");
		await writeFile(output, "");
		const descriptor = { "containerimage.descriptor": { digest: captured } };
		await writeFile(path.join(directory, "merged-agent.json"), JSON.stringify(descriptor));
		const result = spawnSync("bash", ["-e", "-c", String(capture.get("run"))], {
			encoding: "utf8",
			env: {
				...process.env,
				RUNNER_TEMP: directory,
				GITHUB_OUTPUT: output,
				IMAGES: JSON.stringify(["agent"]),
				REUSED_DIGESTS: JSON.stringify(reused === "" ? {} : { agent: reused }),
			},
		});
		// A reused digest is the subject on its own; a build's merge output cannot replace it.
		assert.equal(result.status === 0, valid, result.stderr);
		assert.equal(await readFile(output, "utf8"), valid ? `agent=${digest}\n` : "");
	});
}

void test("canonical tags are withheld until verification for both image builders", async () => {
	const workflow = parseDocument(
		await readFile(".github/workflows/reusable-docker-build.yml", "utf8"),
	);
	// A platform build pushes by digest alone; only the verified index is ever tagged.
	const buildSteps = workflow.getIn(["jobs", "build", "steps"]);
	assert.ok(isSeq(buildSteps));
	const build = asArray(buildSteps.toJSON(), "steps").map((step) => asRecord(step, "step"));
	assert.equal(
		build.some((step) => step.name === "Publish verified image tags"),
		false,
	);
	const dockerfile = build.find((step) => step.name === "Build and push the Dockerfile images");
	assert.ok(dockerfile);
	const inputs = asRecord(dockerfile.with, "build inputs");
	assert.equal(inputs.push, undefined);
	assert.equal(asRecord(dockerfile.env, "build environment").PUBLISH, `\${{ inputs.publish }}`);
	// Each bake target names no tag and pushes by digest only when the run publishes.
	const bake = await readFile("docker/docker-bake.hcl", "utf8");
	assert.doesNotMatch(bake, /\btags\s*=/u);
	for (const target of ["agent", "postgres"]) {
		assert.ok(
			bake.includes(
				`output     = PUBLISH == "true" ? ["type=image,\\"name=\${repository("${target}")}\\",push-by-digest=true,name-canonical=true,push=true"] : ["type=cacheonly"]`,
			),
			target,
		);
	}

	const mergeSteps = workflow.getIn(["jobs", "merge", "steps"]);
	assert.ok(isSeq(mergeSteps));
	const values = asArray(mergeSteps.toJSON(), "steps").map((step) => asRecord(step, "step"));
	const publication = values.findIndex((step) => step.name === "Publish verified image tags");
	const verification = values.findIndex((step) => step.name === "Verify signatures + attestations");
	assert.ok(publication > verification && verification !== -1);
	const staging = values.find((step) => step.name === "Create manifests and push");
	assert.ok(staging);
	assert.ok(values.indexOf(staging) < publication);
	assert.match(
		String(staging.run),
		/--tag "\$repository:ci-\$GITHUB_RUN_ID-\$GITHUB_RUN_ATTEMPT-index"/u,
	);
	assert.doesNotMatch(String(staging.run), /IMAGE_COMMIT|EVENT_IMAGE_TAGS/u);
});

/** How a scenario's registry answers reads of the pushed index, and the waits that it expects; none by default. */
function indexReadsOf(scenario: object): { failures: number; error: string; sleeps: string[] } {
	const field = (name: string): unknown =>
		name in scenario ? Reflect.get(scenario, name) : undefined;
	const failures = field("finalFailures");
	const error = field("finalError");
	const sleeps = field("sleeps");
	return {
		failures: typeof failures === "number" ? failures : 0,
		error: typeof error === "string" ? error : "",
		sleeps: Array.isArray(sleeps) ? sleeps.map(String) : [],
	};
}

/**
 * The reads of a pushed index that found nothing: the waits between them, a log line for each, and the annotation when
 * the time limit is reached.
 */
async function assertIndexReads(
	result: SpawnSyncReturns<string>,
	sleepLog: string,
	sleeps: readonly string[],
	refused: boolean,
): Promise<void> {
	const slept = existsSync(sleepLog) ? await readFile(sleepLog, "utf8") : "";
	assert.deepEqual(slept.trim() === "" ? [] : slept.trim().split("\n"), [...sleeps]);
	if (sleeps.length > 0) {
		assert.match(
			result.stdout,
			/does not serve \S+ yet, 0 s after its push; reading it again in 1 s/u,
		);
	}
	if (sleeps.length > 0 && refused) {
		assert.match(
			result.stdout,
			/::error title=Manifest::The registry did not serve \S+ within 60 s of its push/u,
		);
	}
}

const armLeaf = `sha256:${"b".repeat(64)}`;
const buildIndex = `sha256:${"c".repeat(64)}`;
const mergedIndex = `sha256:${"d".repeat(64)}`;
const platformLeaf = (architecture: string, selected: string) => ({
	platform: { os: "linux", architecture },
	digest: selected,
});
const finalLeaves = [platformLeaf("arm64", armLeaf), platformLeaf("amd64", digest)];
for (const scenario of [
	{ name: "Dockerfile index and Buildpacks leaf match the final index", final: finalLeaves },
	{
		// GHCR can answer "not found" for an index that it accepted a moment ago.
		name: "the pushed index is served after two reads that find nothing",
		final: finalLeaves,
		finalFailures: 2,
		finalError: "not found",
		sleeps: ["1", "2"],
	},
	{
		name: "the pushed index is not served within 60 s",
		final: finalLeaves,
		finalFailures: 99,
		finalError: "not found",
		sleeps: ["1", "2", "4", "8", "15", "15", "15"],
		refused: true,
	},
	{
		name: "another registry error is not read again",
		final: finalLeaves,
		finalFailures: 1,
		finalError: "unauthorized: authentication required",
		sleeps: [],
		refused: true,
	},
	{
		name: "changed final leaf",
		final: [platformLeaf("amd64", buildIndex), platformLeaf("arm64", armLeaf)],
		refused: true,
	},
	{ name: "missing final platform", final: [platformLeaf("amd64", digest)], refused: true },
	{
		name: "duplicate final platform",
		final: [...finalLeaves, platformLeaf("amd64", digest)],
		refused: true,
	},
	{
		name: "unexpected real platform",
		final: [...finalLeaves, platformLeaf("386", digest)],
		refused: true,
	},
	{
		name: "source index missing its platform",
		final: finalLeaves,
		source: [platformLeaf("arm64", digest)],
		refused: true,
		beforeCreate: true,
	},
	{
		name: "source index duplicates its platform",
		final: finalLeaves,
		source: [platformLeaf("amd64", digest), platformLeaf("amd64", digest)],
		refused: true,
		beforeCreate: true,
	},
	{
		name: "source leaf has malformed digest",
		final: finalLeaves,
		source: [platformLeaf("amd64", "bad")],
		refused: true,
		beforeCreate: true,
	},
	{
		name: "missing build artifact",
		final: finalLeaves,
		artifact: "missing",
		refused: true,
		beforeCreate: true,
	},
	{
		name: "multiple build digest files",
		final: finalLeaves,
		artifact: "multiple",
		refused: true,
		beforeCreate: true,
	},
	{
		name: "malformed build digest filename",
		final: finalLeaves,
		artifact: "malformed",
		refused: true,
		beforeCreate: true,
	},
	{
		name: "extra artifact directory",
		final: finalLeaves,
		artifact: "extra",
		refused: true,
		beforeCreate: true,
	},
	{
		name: "a pull request's amd64-only index",
		platforms: ["linux/amd64"],
		artifactArchitectures: ["amd64"],
		final: [platformLeaf("amd64", digest)],
	},
	{
		name: "an arm64 build the run did not request",
		platforms: ["linux/amd64"],
		final: [platformLeaf("amd64", digest)],
		refused: true,
		beforeCreate: true,
	},
	{
		name: "an amd64-only index where both platforms were requested",
		artifactArchitectures: ["amd64"],
		final: [platformLeaf("amd64", digest)],
		refused: true,
		beforeCreate: true,
	},
	{
		name: "an unsupported requested platform",
		platforms: ["linux/386"],
		artifactArchitectures: ["386"],
		final: [platformLeaf("386", digest)],
		refused: true,
		beforeCreate: true,
	},
	{
		name: "an empty platform list",
		platforms: [],
		artifactArchitectures: [],
		final: [],
		refused: true,
		beforeCreate: true,
	},
] as const) {
	const platforms: readonly string[] = ("platforms" in scenario
		? scenario.platforms
		: undefined) ?? ["linux/amd64", "linux/arm64"];
	const architectures: readonly string[] = ("artifactArchitectures" in scenario
		? scenario.artifactArchitectures
		: undefined) ?? ["amd64", "arm64"];
	void test(
		`manifest leaf custody: ${scenario.name}`,
		{ skip: process.platform === "win32" },
		async (t) => {
			const workflow = parseDocument(
				await readFile(".github/workflows/reusable-docker-build.yml", "utf8"),
			);
			const steps = workflow.getIn(["jobs", "merge", "steps"]);
			assert.ok(isSeq(steps));
			const create = steps.items.find(
				(step) => isMap(step) && step.get("name") === "Create manifests and push",
			);
			assert.ok(isMap(create));
			const directory = await mkdtemp(path.join(tmpdir(), "manifest-leaf-custody-"));
			t.after(async () => rm(directory, { recursive: true, force: true }));
			const artifactRoot = path.join(directory, "digests");
			// One directory per image, holding one directory per platform.
			const imageRoot = path.join(artifactRoot, "agent");
			await mkdir(imageRoot, { recursive: true });
			for (const arch of architectures) {
				const sourceDigest = arch === "arm64" ? armLeaf : buildIndex;
				const artifactDirectory = path.join(imageRoot, `linux-${arch}`);
				await mkdir(artifactDirectory);
				if ("artifact" in scenario && scenario.artifact === "missing" && arch === "amd64") {
					continue;
				}
				const file =
					"artifact" in scenario && scenario.artifact === "malformed" && arch === "amd64"
						? "bad"
						: sourceDigest.slice(7);
				await writeFile(path.join(artifactDirectory, file), "");
				if ("artifact" in scenario && scenario.artifact === "multiple" && arch === "amd64") {
					await writeFile(path.join(artifactDirectory, digest.slice(7)), "");
				}
			}
			if ("artifact" in scenario && scenario.artifact === "extra") {
				await mkdir(path.join(imageRoot, "unexpected"));
			}
			const docker = path.join(directory, "docker");
			await writeFile(
				docker,
				String.raw`#!/usr/bin/env node
const fs = require('node:fs');
const args = process.argv.slice(2);
fs.appendFileSync(process.env.CALL_LOG, JSON.stringify(args) + '\n');
if (args[2] === 'create') {
  const at = args.indexOf('--metadata-file');
  fs.writeFileSync(args[at + 1], JSON.stringify({'containerimage.descriptor': {digest: process.env.MERGED_DIGEST}}));
  process.exit(0);
}
const ref = args[3];
if (ref.endsWith(process.env.MERGED_DIGEST)) {
  const reads = Number(fs.existsSync(process.env.READ_COUNT) ? fs.readFileSync(process.env.READ_COUNT, 'utf8') : '0') + 1;
  fs.writeFileSync(process.env.READ_COUNT, String(reads));
  if (reads <= Number(process.env.FINAL_FAILURES)) {
    process.stderr.write('ERROR: ' + ref + ': ' + process.env.FINAL_ERROR + '\n');
    process.exit(1);
  }
}
process.stdout.write(ref.endsWith(process.env.MERGED_DIGEST) ? process.env.FINAL_RAW : ref.endsWith(process.env.BUILD_INDEX) ? process.env.SOURCE_RAW : JSON.stringify({schemaVersion: 2, config: {}, layers: []}));
`,
			);
			await chmod(docker, 0o755);
			const reads = indexReadsOf(scenario);
			// The waits between reads are recorded, not slept.
			const sleepLog = path.join(directory, "sleeps");
			await writeFile(path.join(directory, "sleep"), `#!/bin/sh\necho "$1" >> "${sleepLog}"\n`);
			await chmod(path.join(directory, "sleep"), 0o755);
			const callLog = path.join(directory, "calls");
			await writeFile(callLog, "");
			const result = spawnSync("bash", ["-e", "-c", String(create.get("run"))], {
				cwd: artifactRoot,
				encoding: "utf8",
				env: {
					...process.env,
					PATH: `${directory}${path.delimiter}${process.env.PATH ?? ""}`,
					RUNNER_TEMP: directory,
					INPUTS_REGISTRY: "ghcr.io",
					IMAGE_NAMES: String(workflow.getIn(["env", "IMAGE_NAMES"])),
					BUILT: JSON.stringify(["agent"]),
					PLATFORMS: JSON.stringify(platforms),
					GITHUB_RUN_ID: "77",
					GITHUB_RUN_ATTEMPT: "1",
					CALL_LOG: callLog,
					READ_COUNT: path.join(directory, "reads"),
					FINAL_FAILURES: String(reads.failures),
					FINAL_ERROR: reads.error,
					BUILD_INDEX: buildIndex,
					MERGED_DIGEST: mergedIndex,
					SOURCE_RAW: JSON.stringify({
						manifests:
							"source" in scenario
								? scenario.source
								: [platformLeaf("amd64", digest), platformLeaf("unknown", buildIndex)],
					}),
					FINAL_RAW: JSON.stringify({
						manifests: [
							...scenario.final,
							{ platform: { os: "unknown", architecture: "unknown" }, digest: buildIndex },
						],
					}),
				},
			});
			assert.equal(result.status === 0, !("refused" in scenario), result.stderr);
			await assertIndexReads(result, sleepLog, reads.sleeps, "refused" in scenario);
			const callText = await readFile(callLog, "utf8");
			const calls = callText
				.trim()
				.split("\n")
				.filter(Boolean)
				.map((line) => asArray(JSON.parse(line), "Docker arguments"));
			const created = calls.find((args) => args[2] === "create");
			assert.equal(created === undefined, "beforeCreate" in scenario);
			if (created !== undefined) {
				const sources = architectures.map(
					(arch) => `${image}@${arch === "arm64" ? armLeaf : buildIndex}`,
				);
				assert.deepEqual(created.slice(-sources.length), sources);
				assert.deepEqual(created.slice(3, 5), ["--tag", `${image}:ci-77-1-index`]);
				assert.notEqual(created.at(-sources.length - 1), `${image}@${armLeaf}`);
				assert.deepEqual(calls.at(-1), [
					"buildx",
					"imagetools",
					"inspect",
					`${image}@${mergedIndex}`,
					"--raw",
				]);
			}
			assert.ok(
				steps.items.indexOf(create) <
					steps.items.findIndex(
						(step) => isMap(step) && step.get("name") === "Attest the agent image",
					),
			);
		},
	);
}

const queueRun = "4242";
const pushCommit = "e".repeat(40);
for (const scenario of [
	{ name: "reuses the image its successful queue run built for this commit" },
	{ name: "refuses when the commit has no queue image", missingTag: true },
	{ name: "refuses when the queue image lacks a requested platform", leaves: ["amd64"] },
	{
		name: "refuses when the queue image carries an unrequested platform",
		leaves: ["amd64", "arm64", "386"],
	},
	{ name: "refuses when the signature is not the queue's", signature: false },
	{
		name: "refuses when another run attested the image",
		run: "https://github.com/hephaestus-build/Hephaestus/actions/runs/1/attempts/1",
	},
	{ name: "refuses when no attestation names the commit", attestations: [] },
	{ name: "refuses when the run is not an identifier", queue: "4242/../1" },
] as const) {
	void test(
		`merge-queue reuse: ${scenario.name}`,
		{ skip: process.platform === "win32" },
		async (t) => {
			const workflow = parseDocument(
				await readFile(".github/workflows/reusable-docker-build.yml", "utf8"),
			);
			const mergeSteps = workflow.getIn(["jobs", "merge", "steps"]);
			assert.ok(isSeq(mergeSteps));
			const step: unknown = mergeSteps.items.find(
				(item) => isMap(item) && item.get("name") === "Verify the merge-queue images",
			);
			assert.ok(isMap(step));
			const verify = String(step.get("run"))
				.replaceAll(`\${{ github.repository }}`, repository)
				.replaceAll(`\${{ github.repository_owner }}`, owner)
				.replaceAll(`\${{ github.server_url }}`, "https://github.com");
			assert.ok(!verify.includes(`\${{`));
			const directory = await mkdtemp(path.join(tmpdir(), "queue-reuse-"));
			t.after(async () => rm(directory, { recursive: true, force: true }));
			const log = path.join(directory, "calls");
			await writeFile(log, "");
			const leaves = ("leaves" in scenario ? scenario.leaves : undefined) ?? ["amd64", "arm64"];
			const attestations = ("attestations" in scenario ? scenario.attestations : undefined) ?? [
				{
					verificationResult: {
						signature: {
							certificate: {
								runInvocationURI:
									("run" in scenario ? scenario.run : undefined) ??
									`https://github.com/${repository}/actions/runs/${queueRun}/attempts/1`,
							},
						},
					},
				},
			];
			for (const tool of ["cosign", "gh", "docker"]) {
				const file = path.join(directory, tool);
				await writeFile(
					file,
					`#!/usr/bin/env node
const fs = require('node:fs');
const tool = require('node:path').basename(process.argv[1]);
const args = process.argv.slice(2);
fs.appendFileSync(process.env.CALL_LOG, JSON.stringify([tool, ...args]) + '\\n');
if (tool === 'docker' && args.includes('--format')) {
  if (process.env.MISSING_TAG === 'true') process.exit(1);
  process.stdout.write(JSON.stringify({ digest: process.env.DIGEST }));
} else if (tool === 'docker') {
  process.stdout.write(process.env.RAW);
} else if (tool === 'cosign' && process.env.SIGNATURE === 'false') {
  process.exit(7);
} else if (tool === 'gh') {
  process.stdout.write(process.env.ATTESTATIONS);
}
`,
				);
				await chmod(file, 0o755);
			}
			const output = path.join(directory, "output");
			await writeFile(output, "");
			const result = spawnSync("bash", ["-e", "-c", verify], {
				encoding: "utf8",
				env: {
					...process.env,
					PATH: `${directory}${path.delimiter}${process.env.PATH ?? ""}`,
					CALL_LOG: log,
					GITHUB_OUTPUT: output,
					REUSED: JSON.stringify(["agent"]),
					REGISTRY: "ghcr.io",
					COMMIT: pushCommit,
					QUEUE_RUN: "queue" in scenario ? scenario.queue : queueRun,
					PLATFORMS: JSON.stringify(["linux/amd64", "linux/arm64"]),
					DEFAULT_BRANCH: "main",
					DIGEST: digest,
					MISSING_TAG: String("missingTag" in scenario),
					SIGNATURE: String(!("signature" in scenario)),
					ATTESTATIONS: JSON.stringify(attestations),
					RAW: JSON.stringify({
						manifests: [
							...leaves.map((architecture) => platformLeaf(architecture, armLeaf)),
							{ platform: { os: "unknown", architecture: "unknown" }, digest: buildIndex },
						],
					}),
				},
			});
			// An image that fails any check fails the push, which then publishes nothing: `main` never
			// ships an image the merge group did not test, and does not rebuild it either.
			const reused = Object.keys(scenario).length === 1;
			assert.equal(result.status === 0, reused, result.stderr);
			assert.equal(await readFile(output, "utf8"), reused ? `digests={"agent":"${digest}"}\n` : "");
			if (reused) {
				const recorded = await readFile(log, "utf8");
				const calls = recorded
					.trim()
					.split("\n")
					.map((line) => asArray(JSON.parse(line), "call"));
				const cosign = calls.find((call) => call[0] === "cosign");
				assert.deepEqual(cosign, [
					"cosign",
					"verify",
					`${image}@${digest}`,
					"--certificate-identity-regexp",
					`^https://github\\.com/${repository}/\\.github/workflows/reusable-docker-build\\.yml@refs/heads/gh-readonly-queue/main/`,
					"--certificate-oidc-issuer",
					"https://token.actions.githubusercontent.com",
					"--certificate-github-workflow-repository",
					repository,
					"--certificate-github-workflow-trigger",
					"merge_group",
					"--certificate-github-workflow-sha",
					pushCommit,
				]);
				const attestation = calls.find((call) => call[0] === "gh");
				assert.ok(attestation !== undefined);
				assert.ok(attestation.includes("--source-digest") && attestation.includes(pushCommit));
			}
		},
	);
}

void test("a reused image skips only building, merging and attesting", async () => {
	const workflow = parseDocument(
		await readFile(".github/workflows/reusable-docker-build.yml", "utf8"),
	);
	// The manifest job verifies the reused images itself; no job waits for a runner only to check.
	assert.equal(workflow.hasIn(["jobs", "reuse"]), false);
	assert.equal(workflow.hasIn(["jobs", "build", "needs"]), false);
	const buildCondition = String(workflow.getIn(["jobs", "build", "if"]));
	for (const name of ["server", "agent", "postgres"]) {
		assert.ok(
			buildCondition.includes(
				`(inputs.${name} && !contains(fromJSON(inputs.reuse-images), '${name}'))`,
			),
			name,
		);
	}
	const caller = parseDocument(
		await readFile(".github/workflows/reusable-docker-build.yml", "utf8"),
	);
	const dependencies = caller.getIn(["jobs", "merge", "needs"]);
	assert.ok(isSeq(dependencies));
	assert.deepEqual(dependencies.toJSON(), ["build", "build-arm64"]);
	assert.equal(
		workflow.getIn(["jobs", "merge", "if"]),
		`\${{ (inputs.server || inputs.agent || inputs.postgres) && inputs.publish && !cancelled() && !contains(needs.*.result, 'failure') && !contains(needs.*.result, 'cancelled') }}`,
	);
	// The queue run already scanned the image it built, in the build this skips, and its verdict
	// gated the merge.
	assert.equal(workflow.hasIn(["jobs", "scan"]), false);
	const steps = workflow.getIn(["jobs", "merge", "steps"]);
	assert.ok(isSeq(steps));
	const values = asArray(steps.toJSON(), "steps").map((step) => asRecord(step, "step"));
	const conditions = Object.fromEntries(values.map((step) => [String(step.name), step.if]));
	assert.equal(conditions["Verify the merge-queue images"], "steps.prep.outputs.reused != '[]'");
	// Verification comes before any index is created, any digest captured, and anything signed or tagged.
	const at = (name: string) => values.findIndex((step) => step.name === name);
	for (const later of [
		"Create manifests and push",
		"Capture manifest digests",
		"Sign images with cosign",
		"Publish verified image tags",
	]) {
		assert.ok(at("Verify the merge-queue images") < at(later), later);
	}
	assert.equal(
		asRecord(values[at("Capture manifest digests")]?.env, "capture environment").REUSED_DIGESTS,
		`\${{ steps.reuse.outputs.digests || '{}' }}`,
	);
	for (const skipped of ["Download digests", "Create manifests and push"]) {
		assert.equal(conditions[skipped], "steps.prep.outputs.built != '[]'", skipped);
	}
	for (const name of ["server", "agent", "postgres"]) {
		assert.equal(
			conditions[`Attest the ${name} image`],
			`contains(fromJSON(steps.prep.outputs.built), '${name}')`,
		);
	}
	// The release accepts only the default-branch identity, so a reused image is signed again.
	for (const always of [
		"Capture manifest digests",
		"Sign images with cosign",
		"Verify signatures + attestations",
		"Publish verified image tags",
	]) {
		assert.equal(conditions[always], undefined, always);
	}
});

void test(
	"one reused image that fails verification publishes no reused image",
	{ skip: process.platform === "win32" },
	async (t) => {
		const workflow = parseDocument(
			await readFile(".github/workflows/reusable-docker-build.yml", "utf8"),
		);
		const steps = workflow.getIn(["jobs", "merge", "steps"]);
		assert.ok(isSeq(steps));
		const step: unknown = steps.items.find(
			(item) => isMap(item) && item.get("name") === "Verify the merge-queue images",
		);
		assert.ok(isMap(step));
		const verify = String(step.get("run"))
			.replaceAll(`\${{ github.repository }}`, repository)
			.replaceAll(`\${{ github.repository_owner }}`, owner)
			.replaceAll(`\${{ github.server_url }}`, "https://github.com");
		const directory = await mkdtemp(path.join(tmpdir(), "queue-reuse-pair-"));
		t.after(async () => rm(directory, { recursive: true, force: true }));
		// The second image has no queue tag; the first verifies.
		for (const tool of ["cosign", "gh", "docker"]) {
			const file = path.join(directory, tool);
			await writeFile(
				file,
				`#!/usr/bin/env node
const tool = require('node:path').basename(process.argv[1]);
const args = process.argv.slice(2);
if (tool === 'docker' && args.includes('--format')) {
  if (args.at(-1).includes('/postgres:')) process.exit(1);
  process.stdout.write(JSON.stringify({ digest: process.env.DIGEST }));
} else if (tool === 'docker') {
  process.stdout.write(process.env.RAW);
} else if (tool === 'gh') {
  process.stdout.write(process.env.ATTESTATIONS);
}
`,
			);
			await chmod(file, 0o755);
		}
		const output = path.join(directory, "output");
		await writeFile(output, "");
		const result = spawnSync("bash", ["-e", "-c", verify], {
			encoding: "utf8",
			env: {
				...process.env,
				PATH: `${directory}${path.delimiter}${process.env.PATH ?? ""}`,
				GITHUB_OUTPUT: output,
				REUSED: JSON.stringify(["agent", "postgres"]),
				REGISTRY: "ghcr.io",
				COMMIT: pushCommit,
				QUEUE_RUN: queueRun,
				PLATFORMS: JSON.stringify(["linux/amd64"]),
				DEFAULT_BRANCH: "main",
				DIGEST: digest,
				RAW: JSON.stringify({ manifests: [platformLeaf("amd64", armLeaf)] }),
				ATTESTATIONS: JSON.stringify([
					{
						verificationResult: {
							signature: {
								certificate: {
									runInvocationURI: `https://github.com/${repository}/actions/runs/${queueRun}/attempts/1`,
								},
							},
						},
					},
				]),
			},
		});
		assert.notEqual(result.status, 0);
		// The first image verified; the second is the one refused.
		assert.match(result.stdout, /postgres: the merge-queue image did not verify/u);
		assert.doesNotMatch(result.stdout, /agent: the merge-queue image did not verify/u);
		// Nothing reaches the outputs, so no digest of the verified first image is published either.
		assert.equal(await readFile(output, "utf8"), "");
	},
);

// The publish step runs on Linux; the other tests that run workflow shell skip Windows too.
void test(
	"the branch tag only moves forward",
	{ skip: process.platform === "win32" },
	async (t) => {
		const reusable = parseDocument(
			await readFile(".github/workflows/reusable-docker-build.yml", "utf8"),
		);
		const steps = reusable.getIn(["jobs", "merge", "steps"]);
		assert.ok(isSeq(steps));
		const publication: unknown = steps.items.find(
			(item) => isMap(item) && item.get("name") === "Publish verified image tags",
		);
		assert.ok(isMap(publication));
		const directory = await mkdtemp(path.join(tmpdir(), "branch-tag-"));
		t.after(async () => rm(directory, { recursive: true, force: true }));
		const log = path.join(directory, "calls");
		const agent = "ghcr.io/hephaestus-build/agent";
		const published = `sha256:${"a".repeat(64)}`;
		const commit = "c".repeat(40);
		const tagged = "d".repeat(40);
		// `docker` reads the branch tag's revision label and records the tags it publishes; `gh` answers
		// the comparison of this commit with the tagged one.
		for (const tool of ["docker", "gh"]) {
			await writeFile(
				path.join(directory, tool),
				`#!/usr/bin/env node
const fs = require('node:fs');
const args = process.argv.slice(2);
if (require('node:path').basename(process.argv[1]) === 'gh') {
  if (process.env.COMPARE === 'fail') process.exit(1);
  process.stdout.write(process.env.COMPARE + '\\n');
  process.exit(0);
}
if (args.includes('inspect')) {
  if (process.env.LABEL === 'none') process.exit(1);
  const labels = { 'org.opencontainers.image.revision': process.env.LABEL };
  process.stdout.write(JSON.stringify({ 'linux/amd64': { config: { Labels: labels } } }));
  process.exit(0);
}
fs.appendFileSync(process.env.CALL_LOG, JSON.stringify(args.filter((arg, i) => args[i - 1] === '--tag')) + '\\n');
const index = args.indexOf('--metadata-file');
fs.writeFileSync(args[index + 1], JSON.stringify({ 'containerimage.descriptor': { digest: process.env.DIGEST } }));
`,
			);
			await chmod(path.join(directory, tool), 0o755);
		}
		const all = [`${agent}:main`, `${agent}:ci-7`, `${agent}:${commit}`];
		const withoutBranch = [`${agent}:ci-7`, `${agent}:${commit}`];
		for (const [event, label, comparison, tags] of [
			// The tag names an older commit: it moves forward.
			["push", tagged, "behind", all],
			// The tag names a newer commit: it stays.
			["push", tagged, "ahead", withoutBranch],
			["push", commit, "identical", withoutBranch],
			// Nothing tells the order: it moves, so it never stays behind.
			["push", "none", "behind", all],
			["push", tagged, "fail", all],
			["merge_group", tagged, "ahead", [`${agent}:${commit}`]],
		] as const) {
			await writeFile(log, "");
			const result: SpawnSyncReturns<string> = spawnSync(
				"bash",
				["-e", "-c", String(publication.get("run"))],
				{
					encoding: "utf8",
					env: {
						...process.env,
						PATH: `${directory}${path.delimiter}${process.env.PATH ?? ""}`,
						CALL_LOG: log,
						DIGEST: published,
						LABEL: label,
						COMPARE: comparison,
						RUNNER_TEMP: directory,
						GITHUB_EVENT_NAME: event,
						GITHUB_REPOSITORY: "hephaestus-build/Hephaestus",
						GITHUB_REF_NAME: "main",
						GITHUB_SHA: commit,
						EVENT_IMAGE_TAGS: event === "push" ? "main\nci-7\n\n" : "\n\n\n",
						IMAGE_COMMIT: commit,
						IMAGES: JSON.stringify(["agent"]),
						DIGESTS: JSON.stringify({ agent: published }),
						INPUTS_REGISTRY: "ghcr.io",
					},
				},
			);
			assert.equal(result.status, 0, result.stderr);
			const calls = await readFile(log, "utf8");
			assert.deepEqual(JSON.parse(calls.trim()), tags, `${event}, tag at ${label}, ${comparison}`);
		}
	},
);
