import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { chmodSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";
// oxlint-disable-next-line no-restricted-imports -- polls a real Docker child process until it exits
import { setTimeout } from "node:timers/promises";

import { isAlias, isMap, isSeq, parseDocument } from "yaml";

import { bashRunsRunnerSteps, expandExpressions } from "./ci-contract-support.ts";

const amd64 = `sha256:${"a".repeat(64)}`;
const arm64 = `sha256:${"b".repeat(64)}`;
const artifact = "c".repeat(64);
const index = `sha256:${artifact}`;
const repository = "ghcr.io/example/webapp";
const reference = `${repository}@${index}`;
const checker = path.join(import.meta.dirname, "resolve-image-scan-subject.ts");

// The CLI is used only by the Linux image-scan job. Its Docker process boundary uses a POSIX
// executable fixture; pure manifest-selection tests also run on Windows in scan-main-images.test.ts.
for (const scenario of [
	{
		name: "selects amd64 after arm64 and attestation entries",
		raw: {
			manifests: [
				{ digest: index, platform: { os: "unknown", architecture: "unknown" } },
				{ digest: arm64, platform: { os: "linux", architecture: "arm64" } },
				{ digest: amd64, platform: { os: "linux", architecture: "amd64" } },
			],
		},
		expected: amd64,
	},
	{
		name: "selects arm64 without scanning the host platform or an attestation",
		platform: "linux/arm64",
		raw: {
			manifests: [
				{ digest: index, platform: { os: "unknown", architecture: "unknown" } },
				{ digest: amd64, platform: { os: "linux", architecture: "amd64" } },
				{ digest: arm64, platform: { os: "linux", architecture: "arm64" } },
			],
		},
		expected: arm64,
	},
	{
		name: "rejects a missing arm64 manifest instead of scanning amd64",
		platform: "linux/arm64",
		raw: { manifests: [{ digest: amd64, platform: { os: "linux", architecture: "amd64" } }] },
	},
	{
		name: "rejects an unsupported scan platform before inspecting the image",
		platform: "linux/386",
		raw: {},
		noInspect: true,
	},
	{
		name: "requires an explicit scan platform",
		platform: "",
		raw: {},
		noInspect: true,
	},
	{
		name: "rejects a missing platform instead of scanning the index",
		raw: { manifests: [{ digest: arm64, platform: { os: "linux", architecture: "arm64" } }] },
	},
	{
		name: "rejects an invalid selected digest",
		raw: { manifests: [{ digest: "bad", platform: { os: "linux", architecture: "amd64" } }] },
	},
	{
		name: "rejects an invalid single-manifest digest",
		raw: { config: {}, layers: [] },
		singleDigest: "bad",
		formatLookup: true,
	},
	{ name: "rejects a malformed index declaration", raw: { manifests: null } },
	{ name: "rejects malformed registry JSON", rawText: "{" },
	{ name: "propagates registry failure", raw: { config: {}, layers: [] }, dockerExit: "7" },
	{
		name: "rejects a repository that already names a digest before inspecting it",
		raw: {},
		imageRepository: `ghcr.io/example/webapp@${amd64}`,
		noInspect: true,
	},
	{
		name: "rejects output injection in the image name",
		raw: {},
		imageName: "webapp\ndigest=bad",
		noInspect: true,
	},
	{
		name: "rejects a trailing newline in the repository before inspection",
		raw: {},
		imageRepository: "ghcr.io/example/webapp\n",
		noInspect: true,
	},
	{
		name: "rejects a trailing newline in the image before inspection",
		raw: {},
		imageName: "webapp\n",
		noInspect: true,
	},
	{
		name: "resolves a Buildpacks leaf from its own build digest",
		raw: { config: {}, layers: [] },
		expected: index,
		formatLookup: true,
	},
	{ name: "rejects a missing build digest", built: "", raw: {}, noInspect: true },
	{ name: "rejects a malformed build digest", built: "sha256:bad", raw: {}, noInspect: true },
	{
		name: "rejects a tag in place of the build digest",
		built: "latest",
		raw: {},
		noInspect: true,
	},
	{
		name: "rejects a trailing newline in the build digest",
		built: `${index}\n`,
		raw: {},
		noInspect: true,
	},
] as const) {
	void test(scenario.name, { skip: process.platform === "win32" }, (t) => {
		const directory = mkdtempSync(path.join(tmpdir(), "image-scan-subject-"));
		t.after(() => rmSync(directory, { recursive: true, force: true }));
		const docker = path.join(directory, "docker");
		writeFileSync(
			docker,
			`#!/usr/bin/env node
const fs = require('node:fs');
const args = process.argv.slice(2);
fs.appendFileSync(process.env.CALL_LOG, JSON.stringify(args) + '\\n');
if (process.env.DOCKER_EXIT) process.exit(Number(process.env.DOCKER_EXIT));
process.stdout.write(args.includes('--raw') ? process.env.RAW : process.env.SINGLE_DIGEST);
`,
		);
		chmodSync(docker, 0o755);
		const output = path.join(directory, "output");
		const callLog = path.join(directory, "calls");
		writeFileSync(output, "");
		writeFileSync(callLog, "");
		const platform = ("platform" in scenario ? scenario.platform : undefined) ?? "linux/amd64";
		const result = spawnSync(process.execPath, [checker], {
			encoding: "utf8",
			env: {
				...process.env,
				PATH: `${directory}${path.delimiter}${process.env.PATH ?? ""}`,
				BUILT_DIGEST: "built" in scenario ? scenario.built : index,
				IMAGE_REPOSITORY: "imageRepository" in scenario ? scenario.imageRepository : repository,
				SCAN_PLATFORM: platform,
				INPUT_IMAGE_NAME: "imageName" in scenario ? scenario.imageName : "example/webapp",
				GITHUB_OUTPUT: output,
				RAW: "rawText" in scenario ? scenario.rawText : JSON.stringify(scenario.raw),
				SINGLE_DIGEST: "singleDigest" in scenario ? scenario.singleDigest : index,
				DOCKER_EXIT: "dockerExit" in scenario ? scenario.dockerExit : "",
				CALL_LOG: callLog,
			},
		});
		const emitted = readFileSync(output, "utf8");
		const calls = readFileSync(callLog, "utf8");
		if (scenario.expected === undefined) {
			assert.notEqual(result.status, 0);
			assert.equal(emitted, "", "failed resolution must publish no usable scan subject");
		} else {
			assert.equal(result.status, 0, result.stderr);
			assert.equal(
				emitted,
				`image=webapp\ndigest=${scenario.expected}\nreport-stem=webapp-${platform.replaceAll("/", "-")}\n`,
			);
		}
		if ("noInspect" in scenario) {
			assert.equal(calls, "");
		} else {
			const expectedCalls = [["buildx", "imagetools", "inspect", reference, "--raw"]];
			if ("formatLookup" in scenario) {
				expectedCalls.push([
					"buildx",
					"imagetools",
					"inspect",
					"--format",
					"{{.Manifest.Digest}}",
					reference,
				]);
			}
			assert.equal(calls, expectedCalls.map((args) => `${JSON.stringify(args)}\n`).join(""));
		}
	});
}

for (const stalledLookup of ["raw", "fallback"] as const) {
	void test(
		`aborts a ${stalledLookup} lookup that stalls on every attempt, three times, without publishing a subject`,
		{ skip: process.platform === "win32" },
		async (t) => {
			const directory = mkdtempSync(path.join(tmpdir(), "image-scan-deadline-"));
			const pidFile = path.join(directory, "pid");
			const terminated = path.join(directory, "terminated");
			t.after(() => {
				try {
					process.kill(Number(readFileSync(pidFile, "utf8")), "SIGKILL");
				} catch {
					// The fixture usually exits on the resolver's SIGTERM; clean up a baseline failure too.
				}
				rmSync(directory, { recursive: true, force: true });
			});
			const docker = path.join(directory, "docker");
			const calls = path.join(directory, "calls");
			const deadlineCalls = path.join(directory, "deadlines");
			const outputFile = path.join(directory, "output");
			const preload = path.join(directory, "deadline.mjs");
			writeFileSync(outputFile, "");
			writeFileSync(
				docker,
				String.raw`#!/usr/bin/env node
const fs = require('node:fs');
const args = process.argv.slice(2);
fs.appendFileSync(process.env.CALL_LOG, JSON.stringify(args) + '\n');
if (process.env.STALLED_LOOKUP === 'fallback' && args.includes('--raw')) {
 process.stdout.write(JSON.stringify({ config: {}, layers: [] }));
 process.exit(0);
}
process.on('SIGTERM', () => {
 fs.writeFileSync(process.env.TERMINATED, 'SIGTERM');
 process.exit(0);
});
fs.writeFileSync(process.env.PID_FILE, String(process.pid));
setInterval(() => {}, 1000);
// The resolver can abort once this child can record and handle the signal.
process.kill(Number(process.env.RESOLVER_DEADLINE_PID), 'SIGUSR2');
`,
			);
			chmodSync(docker, 0o755);
			writeFileSync(
				preload,
				String.raw`import assert from 'node:assert/strict';
import { appendFileSync } from 'node:fs';
import { createRequire, syncBuiltinESMExports } from 'node:module';
import { mock } from 'node:test';
// The retry's waits pass at once here; registry-retry.test.ts checks their length.
createRequire(import.meta.url)('node:timers/promises').setTimeout = async () => undefined;
syncBuiltinESMExports();
let deadline = new AbortController();
process.env.RESOLVER_DEADLINE_PID = String(process.pid);
process.on('SIGUSR2', () => deadline.abort(new DOMException('deadline', 'TimeoutError')));
mock.method(AbortSignal, 'timeout', (milliseconds) => {
 assert.equal(milliseconds, 120000);
 appendFileSync(process.env.DEADLINE_LOG, 'deadline\n');
 deadline = new AbortController();
 return deadline.signal;
});
`,
			);
			const result = spawnSync(process.execPath, ["--import", preload, checker], {
				encoding: "utf8",
				timeout: 3000,
				killSignal: "SIGKILL",
				env: {
					...process.env,
					PATH: `${directory}${path.delimiter}${process.env.PATH ?? ""}`,
					BUILT_DIGEST: index,
					IMAGE_REPOSITORY: repository,
					SCAN_PLATFORM: "linux/amd64",
					INPUT_IMAGE_NAME: "example/webapp",
					GITHUB_OUTPUT: outputFile,
					CALL_LOG: calls,
					DEADLINE_LOG: deadlineCalls,
					STALLED_LOOKUP: stalledLookup,
					PID_FILE: pidFile,
					TERMINATED: terminated,
				},
			});
			assert.equal(
				result.error,
				undefined,
				"the resolver must abort before the outer test deadline",
			);
			assert.equal(result.status, 1, result.stderr);
			assert.match(result.stderr, /AbortError/u);
			assert.equal(readFileSync(outputFile, "utf8"), "");
			assert.equal(
				readFileSync(deadlineCalls, "utf8"),
				"deadline\n".repeat(3),
				"each attempt has one deadline, which both of its lookups share",
			);
			const pid = Number(readFileSync(pidFile, "utf8"));
			let childExited = false;
			for (let attempt = 0; attempt < 20; attempt += 1) {
				try {
					process.kill(pid, 0);
				} catch {
					childExited = true;
					break;
				}
				await setTimeout(25);
			}
			assert.equal(childExited, true, "the actual Docker fixture must terminate");
			assert.equal(readFileSync(terminated, "utf8"), "SIGTERM");
			const expectedCalls = [["buildx", "imagetools", "inspect", reference, "--raw"]];
			if (stalledLookup === "fallback") {
				expectedCalls.push([
					"buildx",
					"imagetools",
					"inspect",
					"--format",
					"{{.Manifest.Digest}}",
					reference,
				]);
			}
			assert.equal(
				readFileSync(calls, "utf8"),
				expectedCalls
					.map((args) => `${JSON.stringify(args)}\n`)
					.join("")
					.repeat(3),
			);
		},
	);
}

const publication = parseDocument(
	readFileSync(".github/workflows/reusable-docker-build.yml", "utf8"),
);
const building = parseDocument(readFileSync(".github/workflows/ci-images.yml", "utf8"));

/** The shell of a step that runs on the Linux image runners. */
function shellOf(workflow: typeof building, job: string, name: string): string {
	const raw = workflow.getIn(["jobs", job, "steps"]);
	const steps = isAlias(raw) ? raw.resolve(workflow) : raw;
	assert.ok(isSeq(steps));
	const step = steps.items.find((item) => isMap(item) && item.get("name") === name);
	assert.ok(isMap(step), `${job}: ${name}`);
	return String(step.get("run"));
}

void test("the builds hand their digests to the scan and the publication as they pushed them", () => {
	for (const [job, platform, output] of [
		["build", "linux/amd64", "amd64-digests"],
		["build-arm64", "linux/arm64", "arm64-digests"],
	] as const) {
		assert.equal(building.getIn(["jobs", job, "env", "IMAGE_PLATFORM"]), platform);
		assert.equal(
			building.getIn(["jobs", job, "outputs", "digests"]),
			`\${{ steps.digests.outputs.digests }}`,
		);
		assert.equal(
			building.getIn(["on", "workflow_call", "outputs", output, "value"]),
			`\${{ jobs.${job}.outputs.digests }}`,
		);
		const caller = parseDocument(readFileSync(".github/workflows/cicd.yml", "utf8"));
		assert.equal(
			caller.getIn(["jobs", "Docker", "with", output]),
			`\${{ needs.Image-build.outputs.${output} }}`,
		);
		assert.equal(publication.getIn(["on", "workflow_call", "inputs", output, "required"]), true);
		const context = (inputs: Record<string, string>) =>
			JSON.parse(
				expandExpressions(publication.getIn(["env", "BUILT_DIGESTS"]), { inputs }),
			) as unknown;
		assert.deepEqual(
			context({ "amd64-digests": "", "arm64-digests": "", [output]: '{"runtime":"a"}' }),
			{
				"linux/amd64": {},
				"linux/arm64": {},
				[platform]: { runtime: "a" },
			},
		);
	}
});

void test(
	"the scan reads every image and platform by the build's digest, and one refusal fails it after the others",
	{ skip: process.platform === "win32" || !bashRunsRunnerSteps() },
	(t) => {
		const directory = mkdtempSync(path.join(tmpdir(), "image-scan-"));
		t.after(() => rmSync(directory, { recursive: true, force: true }));
		const calls = path.join(directory, "calls");
		// The resolver answers with the leaf of the digest that it was given. The scan refuses REFUSED.
		writeFileSync(
			path.join(directory, "node"),
			`#!/bin/bash
case "$1" in
  scripts/resolve-image-scan-subject.ts)
    echo "image=\${INPUT_IMAGE_NAME##*/}" >> "$GITHUB_OUTPUT"
    echo "digest=leaf-of-$SCAN_PLATFORM-$IMAGE_REPOSITORY@$BUILT_DIGEST" >> "$GITHUB_OUTPUT" ;;
  scripts/scan-built-image.ts)
    shift; echo "$*" >> "$CALL_LOG"
    echo "scan $1 on $2"
    if [ "$1 $2" = "$KILLED" ]; then
      worker=$PPID
      kill -KILL "$worker"
      exit 0
    fi
    if [ "$EXPECT_OVERLAP" = true ] && [ "$1" = server ]; then
      [ "$TRIVY_CACHE_BACKEND" = memory ] || exit 97
      for i in {1..100}; do
        [ "$(grep -c '^server ' "$CALL_LOG")" = 2 ] && break
        sleep 0.02
      done
      [ "$(grep -c '^server ' "$CALL_LOG")" = 2 ] || exit 98
    fi
    [ "$1 $2" != "$REFUSED" ] ;;
  *) exit 99 ;;
esac
`,
		);
		chmodSync(path.join(directory, "node"), 0o755);
		const script = shellOf(publication, "scan", "Enforce the release vulnerability policy");
		const digests = {
			"linux/amd64": { server: "sha256:server-amd64", runtime: "sha256:runtime-amd64" },
			"linux/arm64": { server: "sha256:server-arm64", runtime: "sha256:runtime-arm64" },
		};
		const scan = (environment: Record<string, string> = {}) => {
			writeFileSync(calls, "");
			const result = spawnSync("bash", ["-e", "-c", script], {
				cwd: directory,
				encoding: "utf8",
				env: {
					...process.env,
					PATH: `${directory}${path.delimiter}${process.env.PATH ?? ""}`,
					RUNNER_TEMP: directory,
					CALL_LOG: calls,
					REFUSED: "none",
					KILLED: "none",
					TRIVY_SKIP_JAVA_DB_UPDATE: "true",
					EXPECT_OVERLAP: "false",
					GITHUB_EVENT_NAME: "merge_group",
					REGISTRY: "ghcr.io",
					IMAGE_NAMES: String(publication.getIn(["env", "IMAGE_NAMES"])),
					INPUTS: JSON.stringify({ server: true, runtime: true, postgres: true }),
					// The merge group of this push built PostgreSQL and scanned it.
					REUSE_IMAGES: '["postgres"]',
					PLATFORMS: '["linux/amd64","linux/arm64"]',
					BUILT_DIGESTS: JSON.stringify(digests),
					...environment,
				},
			});
			return { ...result, calls: readFileSync(calls, "utf8").trim().split("\n") };
		};
		const every = Object.entries(digests).flatMap(([platform, images]) =>
			Object.entries(images).map(([image, digest]) => {
				const subject = `ghcr.io/hephaestus-build/${image}`;
				return `${image} ${platform} leaf-of-${platform}-${subject}@${digest} ${subject} reports`;
			}),
		);
		const passed = scan({ EXPECT_OVERLAP: "true" });
		assert.equal(passed.status, 0, passed.stderr);
		assert.deepEqual(passed.calls.toSorted(), every.toSorted());

		for (const platform of ["linux/amd64", "linux/arm64"]) {
			const block = passed.stdout.split(`::group::Scan ${platform}\n`)[1]?.split("::endgroup::")[0];
			assert.equal(block, `scan server on ${platform}\nscan runtime on ${platform}\n`);
			const refused = scan({ REFUSED: `server ${platform}` });
			assert.equal(refused.status, 1);
			assert.deepEqual(refused.calls.toSorted(), every.toSorted());
			assert.ok(
				refused.stdout.includes(
					`::error::The vulnerability scan or policy failed for: server (${platform})`,
				),
			);
		}
		// Kill the platform shell that owns the scan. Even a push must fail if that worker never
		// reports a verdict, while the other platform must still finish.
		const killed = scan({ KILLED: "server linux/arm64", GITHUB_EVENT_NAME: "push" });
		assert.equal(killed.status, 1);
		assert.match(
			killed.stdout,
			/::group::Scan linux\/arm64\n::error::Image scan failed for linux\/arm64\nscan server on linux\/arm64\n::endgroup::/u,
		);
		assert.deepEqual(killed.calls.toSorted(), every.slice(0, 3).toSorted());
		const fallback = scan({ TRIVY_SKIP_JAVA_DB_UPDATE: "", REFUSED: "server linux/amd64" });
		assert.equal(fallback.status, 1);
		assert.deepEqual(fallback.calls, every, "a late Java index download serializes the platforms");
		// ADR 0174: a push to main reports a refusal and judges no change.
		const pushed = scan({ REFUSED: "server linux/amd64", GITHUB_EVENT_NAME: "push" });
		assert.equal(pushed.status, 0, pushed.stderr);
		assert.match(pushed.stdout, /::warning::/u);

		// An image without the build's digest is never scanned under another name.
		const { "linux/amd64": amd64Digests } = digests;
		for (const incomplete of [
			{ "linux/amd64": amd64Digests, "linux/arm64": {} },
			{ "linux/amd64": {}, "linux/arm64": digests["linux/arm64"] },
		]) {
			assert.notEqual(scan({ BUILT_DIGESTS: JSON.stringify(incomplete) }).status, 0);
			assert.notEqual(
				scan({ BUILT_DIGESTS: JSON.stringify(incomplete), GITHUB_EVENT_NAME: "push" }).status,
				0,
			);
		}
		for (const platforms of ["[]", "false", '["linux/amd64","linux/amd64"]', '["linux/386"]']) {
			assert.notEqual(scan({ PLATFORMS: platforms }).status, 0);
		}
		const single = scan({ PLATFORMS: '["linux/amd64"]' });
		assert.equal(single.status, 0, single.stderr);
		assert.deepEqual(single.calls, every.slice(0, 2));
	},
);

// The export step runs on the Linux build runners only; its shell reads its image list with jq.
void test(
	"a build hands over the digest of every image it built, or fails",
	{ skip: process.platform === "win32" },
	(t) => {
		const directory = mkdtempSync(path.join(tmpdir(), "digest-output-"));
		t.after(() => rmSync(directory, { recursive: true, force: true }));
		const output = path.join(directory, "output");
		const buildpacks = `sha256:${"b".repeat(64)}`;
		const exported = (environment: Record<string, string>) => {
			writeFileSync(output, "");
			const result = spawnSync("bash", ["-e", "-c", shellOf(building, "build", "Export digests")], {
				encoding: "utf8",
				env: {
					...process.env,
					GITHUB_OUTPUT: output,
					RUNTIME_DIGEST: "",
					POSTGRES_DIGEST: "",
					BUILDPACKS_DIGEST: "",
					BUILDPACKS_OUTCOME: "success",
					BAKE_OUTCOME: "success",
					...environment,
				},
			});
			return { ...result, output: readFileSync(output, "utf8") };
		};
		const complete = exported({
			IMAGES: JSON.stringify(["server", "runtime"]),
			RUNTIME_DIGEST: index,
			BUILDPACKS_DIGEST: buildpacks,
		});
		assert.equal(complete.status, 0, complete.stderr);
		assert.equal(
			complete.output,
			`digests=${JSON.stringify({ server: buildpacks, runtime: index })}\n`,
		);
		// An image that the build did not report fails the export.
		const missing = exported({
			IMAGES: JSON.stringify(["runtime", "postgres"]),
			RUNTIME_DIGEST: index,
		});
		assert.notEqual(missing.status, 0);
		assert.equal(missing.output, "");
		assert.match(missing.stdout, /::error::No digest produced for postgres/u);
		// A failed build names its own error, so the export does not blame a missing digest.
		const failed = exported({ IMAGES: JSON.stringify(["server"]), BUILDPACKS_OUTCOME: "failure" });
		assert.notEqual(failed.status, 0);
		assert.equal(failed.output, "");
		assert.match(failed.stdout, /::notice::server has no digest: its build step failed/u);
		assert.doesNotMatch(failed.stdout, /No digest produced/u);
	},
);
