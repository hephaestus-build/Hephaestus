import assert from "node:assert/strict";
import { execFileSync, spawn } from "node:child_process";
import { randomBytes, randomInt } from "node:crypto";
import { once } from "node:events";
import { mkdtemp, readFile, rm } from "node:fs/promises";
import { createServer } from "node:net";
import { tmpdir } from "node:os";
import path from "node:path";
import { Workers } from "./workers.ts";

const cwd = path.resolve(import.meta.dirname, "..");
execFileSync(process.execPath, ["build.ts"], { cwd, stdio: "inherit" });

const server = path.resolve(cwd, "../server");
const suite = "de.tum.cit.aet.hephaestus.reviews.runs.ReviewRuntimeIntegrationTest";
const report = path.join(
	server,
	"application/build/test-results/integrationTest",
	`TEST-${suite}.xml`,
);

async function verifyResults() {
	const xml = await readFile(report, "utf8");
	const summary = /<testsuite [^>]+>/u.exec(xml)?.[0];
	assert.ok(summary !== undefined, "Missing runtime test suite");
	for (const count of ["skipped", "errors", "failures"]) {
		assert.ok(summary.includes(`${count}="0"`), `Unexpected ${count} in runtime suite`);
	}
	for (const name of [
		"shouldRefuseACallbackWhenTheWorkerCredentialIsMissing",
		"shouldStoreTheAnswerWithItsQuotesWhenTheOtherWorkflowStops",
	]) {
		assert.ok(xml.includes(`<testcase name="${name}(`), `Missing JUnit result for ${name}`);
	}
}

// Keep the callback outside the ephemeral range while Spring starts, as FixedGatewayPort does.
async function callbackPort() {
	for (let attempt = 0; attempt < 100; attempt += 1) {
		const port = randomInt(10_000, 32_768);
		const socket = createServer();
		socket.listen(port, "127.0.0.1");
		try {
			await once(socket, "listening");
		} catch {
			continue;
		}
		socket.close();
		await once(socket, "close");
		return port;
	}
	throw new Error("No free callback port");
}

const token = randomBytes(32).toString("hex");
const state = await mkdtemp(path.join(tmpdir(), "review-"));
try {
	await using workers = new Workers();
	const callback = await callbackPort();
	const { port: loader } = await workers.serve("loader");
	const { port: engine } = await workers.serve(
		"engine",
		[
			`--external-addr=java=127.0.0.1:${callback}`,
			`--external-addr=executor=127.0.0.1:${loader}`,
			`--directory-path=do-storage=${state}`,
		],
		{ HEPHAESTUS_RUNTIME_TOKEN: token, MODEL_BINDINGS: "{}" },
	);
	// A stale success cannot stand in for a missing test report.
	await rm(report, { force: true });
	const test = spawn(
		"./gradlew",
		[
			"--no-configuration-cache",
			...(process.env.GITHUB_ACTIONS === "true" ? ["-PpackagedServer=true"] : []),
			":application:integrationTest",
			// Gradle does not track the worker bundle as an input to the Java test.
			"--rerun",
			"--tests",
			suite,
		],
		{
			cwd: server,
			stdio: "inherit",
			env: {
				...process.env,
				HEPHAESTUS_RUNTIME_URL: `http://127.0.0.1:${engine}`,
				HEPHAESTUS_RUNTIME_PORT: String(callback),
				HEPHAESTUS_RUNTIME_TOKEN: token,
				HEPHAESTUS_REVIEW_TEST: "true",
				// The name selects the class. A shard filter would leave it out.
				HEPHAESTUS_INTEGRATION_SHARD: "",
			},
		},
	);
	const exit = await once(test, "exit");
	assert.equal(exit[0], 0);
	await verifyResults();
} finally {
	await rm(state, { recursive: true, force: true });
}
