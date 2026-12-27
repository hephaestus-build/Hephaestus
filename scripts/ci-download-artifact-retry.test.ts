import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { once } from "node:events";
import { mkdir, mkdtemp, readFile, readdir, rm, writeFile } from "node:fs/promises";
import { createServer, type RequestListener } from "node:http";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { parse } from "yaml";

import { asArray, asRecord, isRecord } from "./lib/json.ts";
import { output } from "./lib/process.ts";

const ACTION = "./.github/actions/download-artifact-retry";
/** A ZIP archive with one file, `classes/Main.class`, that holds "compiled". */
const ARCHIVE = Buffer.from(
	"UEsDBBQAAAAAAAAAIQAYCLZeCAAAAAgAAAASAAAAY2xhc3Nlcy9NYWluLmNsYXNzY29tcGlsZWRQSwECFAMUAAAAAAAAACEAGAi2XggAAAAIAAAAEgAAAAAAAAAAAAAApAEAAAAAY2xhc3Nlcy9NYWluLmNsYXNzUEsFBgAAAAABAAEAQAAAADgAAAAAAA==",
	"base64",
);
const DIGEST = `sha256:${createHash("sha256").update(ARCHIVE).digest("hex")}`;

/**
 * An `unzip` whose first run always loses the race: it reports that it runs, gives another download two seconds to
 * create `classes`, and then creates it, as `unzip` does after it saw none. The real `unzip` unpacks.
 */
const SLOW_UNZIP = `#!/bin/bash
set -e
PATH="\${PATH#*:}"
if [ -p "$RUNNER_TEMP/unzip-runs" ]; then
  echo > "$RUNNER_TEMP/unzip-runs"
  rm "$RUNNER_TEMP/unzip-runs"
  for _ in {1..20}; do [ -e "$5/classes" ] || sleep 0.1; done
  mkdir "$5/classes"
fi
exec unzip "$@"
`;

/** What the API records of an artifact; a higher ID is a later upload. */
const record = (id: number, digest: string) => ({
	id,
	digest,
	created_at: `2026-12-18T23:45:0${id}Z`,
});

async function listen(handler: RequestListener) {
	const server = createServer(handler);
	server.listen(0, "127.0.0.1");
	await once(server, "listening");
	const address = server.address();
	assert.ok(address !== null && typeof address === "object");
	return {
		url: `http://127.0.0.1:${address.port}`,
		close: () => {
			server.closeAllConnections();
			server.close();
		},
	};
}

/** Runs the action's script once for each phase, against a fake API whose archive requests end as `attempts` says. */
async function download(
	attempts: readonly ("trickle" | "error" | "serve")[],
	{
		digest = DIGEST,
		name = "server-build-42",
		artifactId = "",
		artifacts = [7],
		phases = [""],
		overlap = false,
	} = {},
) {
	const action = asRecord(
		parse(await readFile(".github/actions/download-artifact-retry/action.yml", "utf8")),
		"action",
	);
	const [step] = asArray(asRecord(action.runs, "runs").steps, "steps");
	const script = String(asRecord(step, "step").run);
	assert.ok(script.includes("--speed-limit 1000000 --speed-time 30 --max-time 180"));
	assert.ok(script.includes("--retry 2 --retry-all-errors"));

	const requests: string[] = [];
	let archives = 0;
	const storage = await listen((request, response) => {
		assert.equal(request.headers.authorization, undefined, "the token stays with the API");
		const attempt = attempts[archives] ?? "error";
		archives += 1;
		if (attempt === "serve") {
			response.end(ARCHIVE);
		} else if (attempt === "error") {
			response.writeHead(503).end();
		} else {
			// A connection that always sends something and never ends: no stall timer stops it.
			response.writeHead(200, { "content-length": ARCHIVE.length });
			const timer = setInterval(() => {
				response.write(ARCHIVE.subarray(0, 1));
			}, 100);
			response.on("close", () => {
				clearInterval(timer);
			});
		}
	});
	const api = await listen((request, response) => {
		assert.equal(request.headers.authorization, "Bearer token");
		requests.push(request.url ?? "");
		if (request.url?.endsWith("/zip") === true) {
			response.writeHead(302, { location: `${storage.url}/archive` }).end();
		} else if (request.url?.includes("/runs/") === true) {
			response.end(JSON.stringify({ artifacts: artifacts.map((id) => record(id, digest)) }));
		} else {
			response.end(JSON.stringify(record(7, digest)));
		}
	});
	const directory = await mkdtemp(path.join(tmpdir(), "download-artifact-"));
	try {
		const destination = path.join(directory, "server");
		const env = {
			PATH: process.env.PATH ?? "",
			RUNNER_TEMP: directory,
			GITHUB_API_URL: api.url,
			GITHUB_REPOSITORY: "owner/repository",
			GITHUB_RUN_ID: "42",
			GITHUB_TOKEN: "token",
			NAME: artifactId === "" ? name : "",
			ARTIFACT_ID: artifactId,
			DESTINATION: destination,
		};
		const run = async (phase: string, target = destination) => {
			try {
				const stdout = await output(
					"bash",
					["-c", script.replace("--speed-time 30", "--speed-time 1")],
					{ env: { ...env, PHASE: phase, DESTINATION: target } },
				);
				return { code: 0, output: stdout };
			} catch (error) {
				const failed = asRecord(error, "process error");
				return { code: failed.code, output: `${String(failed.stdout)}${String(failed.stderr)}` };
			}
		};
		const results = [];
		for (const phase of phases) {
			results.push({ ...(await run(phase)), archives });
		}
		if (overlap) {
			const bin = path.join(directory, "bin");
			await mkdir(bin);
			await writeFile(path.join(bin, "unzip"), SLOW_UNZIP, { mode: 0o755 });
			env.PATH = `${bin}:${env.PATH}`;
			const inner = path.join(directory, "server/classes/test");
			const unzipRuns = path.join(directory, "unzip-runs");
			await output("mkfifo", [unzipRuns]);
			results.push({ ...(await run("start")), archives });
			// The inner download starts when the outer one is inside its unzip.
			await output("timeout", ["30", "cat", unzipRuns]);
			for (const [phase, target] of [
				["start", inner],
				["wait", destination],
				["wait", inner],
			] as const) {
				results.push({ ...(await run(phase, target)), archives });
			}
			// Before the content is read, so that a failed download names its reason.
			assert.deepEqual(
				results.map(({ code }) => code),
				[0, 0, 0, 0],
				results.map((result) => result.output).join("\n"),
			);
		}
		const result = results.at(-1);
		assert.ok(result);
		const entries = await readdir(directory);
		return {
			...result,
			requests,
			archives,
			earlier: results.slice(0, -1),
			content: entries.includes("server")
				? await readFile(path.join(destination, "classes/Main.class"), "utf8")
				: undefined,
		};
	} finally {
		api.close();
		storage.close();
		await rm(directory, { recursive: true, force: true });
	}
}

void test(
	"a download that only trickles ends, and the next attempt gets the artifact",
	{ skip: process.platform === "win32" },
	async () => {
		const result = await download(["trickle", "serve"]);
		assert.equal(result.code, 0, result.output);
		assert.equal(result.content, "compiled");
		assert.equal(result.archives, 2);
		assert.deepEqual(result.requests, [
			"/repos/owner/repository/actions/runs/42/artifacts?name=server-build-42",
			"/repos/owner/repository/actions/artifacts/7/zip",
			// The signed storage URL expires, so each attempt asks the API for a new one.
			"/repos/owner/repository/actions/artifacts/7/zip",
		]);
	},
);

void test(
	"the newest artifact counts when a rerun uploaded the name again",
	{ skip: process.platform === "win32" },
	async () => {
		const result = await download(["serve"], { name: "server build&x", artifacts: [3, 8, 5] });
		assert.equal(result.code, 0, result.output);
		assert.deepEqual(result.requests, [
			"/repos/owner/repository/actions/runs/42/artifacts?name=server%20build%26x",
			"/repos/owner/repository/actions/artifacts/8/zip",
		]);
	},
);

void test(
	"an artifact ID is read from any run of the repository",
	{ skip: process.platform === "win32" },
	async () => {
		const result = await download(["serve"], { artifactId: "7" });
		assert.equal(result.code, 0, result.output);
		assert.equal(result.content, "compiled");
		assert.deepEqual(result.requests, [
			"/repos/owner/repository/actions/artifacts/7",
			"/repos/owner/repository/actions/artifacts/7/zip",
		]);
	},
);

void test(
	"a lost, altered or missing artifact fails the step and extracts nothing",
	{ skip: process.platform === "win32" },
	async () => {
		const [lost, altered, undigested, missing, unnamed] = await Promise.all([
			download(["error", "error", "error", "serve"]),
			download(["serve"], { digest: `sha256:${"0".repeat(64)}` }),
			download(["serve"], { digest: "" }),
			download(["serve"], { artifacts: [] }),
			download(["serve"], { name: "" }),
		]);
		assert.equal(lost.archives, 3, "three attempts");
		for (const result of [lost, altered, undigested, missing, unnamed]) {
			assert.notEqual(result.code, 0, result.output);
			assert.equal(result.content, undefined);
		}
		assert.match(lost.output, /::error::GitHub did not serve actions\/artifacts\/7\/zip/u);
		assert.match(altered.output, /::error::Artifact 7 does not match its digest/u);
		assert.match(undigested.output, /::error::GitHub recorded no SHA-256 digest for artifact 7/u);
		assert.match(missing.output, /::error::This run has no artifact named server-build-42/u);
		assert.match(unnamed.output, /::error::Give the name or the artifact-id/u);
		assert.deepEqual(unnamed.requests, []);
	},
);

void test(
	"a download in the background does not hold its start, and the wait ends as the download ended",
	{ skip: process.platform !== "linux" },
	async () => {
		const phases = ["start", "wait"];
		const [served, lost, altered, unstarted, twice, both] = await Promise.all([
			download(["trickle", "serve"], { phases }),
			download(["error", "error", "error"], { phases }),
			download(["serve"], { phases, digest: `sha256:${"0".repeat(64)}` }),
			download(["serve"], { phases: ["wait"] }),
			// Its wait also keeps the cleanup of the test from racing with the first download.
			download(["trickle", "serve"], { phases: ["start", "start", "wait"] }),
			download(["serve", "serve"], { phases: [], overlap: true }),
		]);
		assert.equal(served.code, 0, served.output);
		assert.equal(served.content, "compiled");
		assert.ok(Number(served.earlier[0]?.archives) < served.archives, "start returned first");
		for (const { earlier } of [served, lost, altered]) {
			assert.deepEqual(
				earlier.map(({ code }) => code),
				[0],
			);
		}
		assert.notEqual(lost.code, 0);
		assert.match(lost.output, /::error::GitHub did not serve actions\/artifacts\/7\/zip/u);
		assert.notEqual(altered.code, 0);
		assert.match(altered.output, /::error::Artifact 7 does not match its digest/u);
		assert.equal(altered.content, undefined);
		assert.notEqual(unstarted.code, 0);
		assert.match(unstarted.output, /::error::wait ran without a start/u);
		const [, second] = twice.earlier;
		assert.ok(second);
		assert.notEqual(second.code, 0);
		assert.match(second.output, /::error::This job has already started a download/u);
		assert.equal(twice.code, 0, twice.output);
		assert.equal(twice.content, "compiled", "the refused start leaves the first download alone");
		// restore-server-build starts a second download to a directory inside the first one's.
		assert.equal(both.content, "compiled");
		assert.equal(both.archives, 2);
	},
);

void test("each background download has a wait after it in the same job", async () => {
	const steps = await allSteps();
	const phased = steps.filter(
		({ file, step }) =>
			file.startsWith(".github/workflows/") &&
			String(step.uses) === "./.github/actions/restore-server-build",
	);
	const jobs = Map.groupBy(phased, ({ file, job }) => `${file}: ${job}`);
	assert.ok(jobs.size >= 5);
	for (const [name, restores] of jobs) {
		assert.deepEqual(
			restores.map(({ step }) => asRecord(step.with, "with").phase),
			["start", "wait"],
			name,
		);
	}
	const downloads = Map.groupBy(
		steps.filter(
			({ file, step }) =>
				file.startsWith(".github/workflows/") &&
				step.uses === ACTION &&
				isRecord(step.with) &&
				step.with.phase !== undefined,
		),
		({ file, job }) => `${file}: ${job}`,
	);
	assert.deepEqual([...downloads.keys()].toSorted(), [
		".github/workflows/ci-images.yml: build",
		".github/workflows/ci-images.yml: build-arm64",
	]);
	for (const [name, pair] of downloads) {
		const [start, wait, ...more] = pair.map(({ step }) => asRecord(step.with, "with"));
		assert.deepEqual([start?.phase, wait?.phase, more.length], ["start", "wait", 0], name);
		// The wait finds its start by the path.
		assert.equal(wait?.path, start?.path, name);
	}
});

/** Every step of the workflows and the composite actions, with the file, the job and its permissions. */
async function allSteps() {
	const [workflows, actions] = await Promise.all([
		readdir(".github/workflows"),
		readdir(".github/actions"),
	]);
	const files = [
		...workflows.map((name) => `.github/workflows/${name}`),
		...actions.map((name) => `.github/actions/${name}/action.yml`),
	].filter((file) => /\.ya?ml$/u.test(file));
	const sources = await Promise.all(
		files.map(async (file) => ({
			file,
			document: asRecord(parse(await readFile(file, "utf8")), file),
		})),
	);
	return sources.flatMap(({ file, document }) => {
		const jobs = isRecord(document.jobs) ? document.jobs : { action: document.runs };
		return Object.entries(jobs).flatMap(([name, job]) =>
			isRecord(job) && Array.isArray(job.steps)
				? job.steps.filter(isRecord).map((step) => ({
						file,
						job: name,
						step,
						permissions: job.permissions ?? document.permissions,
					}))
				: [],
		);
	});
}

void test("the large artifacts are downloaded with a time limit and retries", async () => {
	const steps = await allSteps();
	const direct = steps.filter(({ step }) =>
		String(step.uses).startsWith("actions/download-artifact@"),
	);
	assert.ok(direct.length > 0);
	// An action takes the artifact as an input, so the call does not show which one it downloads.
	assert.deepEqual(
		direct.filter(({ file }) => file.startsWith(".github/actions/")),
		[],
	);
	for (const { file, step } of direct) {
		assert.doesNotMatch(
			JSON.stringify(step.with),
			/SERVER_BUILD_ARTIFACT|application-artifact|database-artifact|reuse\.outputs/u,
			`${file}: the packaged server and the advisory database go through ${ACTION}`,
		);
	}
	assert.ok(steps.filter(({ step }) => step.uses === ACTION).length >= 6);
});

void test("each job that downloads an artifact through the API may read the run's artifacts", async () => {
	const steps = await allSteps();
	const reaches = new Set([ACTION]);
	for (const { file, step } of steps) {
		if (file.startsWith(".github/actions/") && step.uses === ACTION) {
			reaches.add(`./${path.posix.dirname(file)}`);
		}
	}
	assert.deepEqual([...reaches].toSorted(), [
		"./.github/actions/download-artifact-retry",
		"./.github/actions/download-trivy-db",
		"./.github/actions/restore-server-build",
	]);
	const jobs = steps.filter(
		({ file, step }) =>
			file.startsWith(".github/workflows/") &&
			reaches.has(String(step.uses)) &&
			// Without a database artifact, this action reads the registry.
			(!String(step.uses).endsWith("/download-trivy-db") ||
				(isRecord(step.with) && step.with["database-artifact"] !== undefined)),
	);
	assert.ok(jobs.length >= 20);
	for (const { file, step, permissions } of jobs) {
		assert.equal(
			isRecord(permissions) ? permissions.actions : undefined,
			"read",
			`${file}: ${String(step.uses)}`,
		);
	}
});

void test("a cache restore that stalls becomes a miss, not a wait of ten minutes per segment", async () => {
	const steps = await allSteps();
	const restores = steps.filter(({ step }) =>
		/^(?:actions\/cache(?:\/restore)?|gradle\/actions\/setup-gradle)@/u.test(String(step.uses)),
	);
	assert.ok(restores.length >= 7);
	for (const { file, step } of restores) {
		assert.equal(
			isRecord(step.env) ? step.env.SEGMENT_DOWNLOAD_TIMEOUT_MINS : undefined,
			"1",
			`${file}: ${String(step.name ?? step.id)}`,
		);
	}
});

void test("the setup actions and the image builds limit the time of each image pull", async () => {
	const steps = await allSteps();
	const pulls = steps
		.filter(({ file }) => file.startsWith(".github/actions/") || file.endsWith("/ci-images.yml"))
		.flatMap(({ file, step }) =>
			(typeof step.run === "string" ? step.run : "")
				.split("\n")
				.filter((line) => line.includes("docker pull"))
				.map((line) => ({ file, line })),
		);
	assert.ok(pulls.length >= 3);
	for (const { file, line } of pulls) {
		assert.match(line, /timeout \d+m docker pull/u, file);
	}
	assert.match(
		await readFile("scripts/ci-browser.ts", "utf8"),
		/run\("timeout", \["3m", "docker", "pull", reference\]\)/u,
	);
});
