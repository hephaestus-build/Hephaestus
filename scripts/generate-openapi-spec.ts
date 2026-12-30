// Scrape the supplied CI artifact, or build a local JAR when HEPHAESTUS_APPLICATION_JAR is unset.
import { spawn } from "node:child_process";
import { randomBytes } from "node:crypto";
import { once } from "node:events";
import { readFile, rm, writeFile } from "node:fs/promises";
import { createServer } from "node:net";
import path from "node:path";
import process from "node:process";
import { setTimeout as sleep } from "node:timers/promises";

import { stringify } from "yaml";

import { executableJar, serverDirectory } from "./lib/application-jar.ts";
import { asRecord, parseJson } from "./lib/json.ts";

const specification = path.join(serverDirectory, "openapi.yaml");
/** The routes that a sandbox calls (AgentGatewayDescriptionConfiguration), kept apart from the public API. */
const agentGateway = path.join(serverDirectory, "agent-gateway.yaml");
const startupBudgetMs = 180_000;

async function freePort(): Promise<number> {
	const probe = createServer().listen(0, "127.0.0.1");
	await once(probe, "listening");
	const address = probe.address();
	probe.close();
	await once(probe, "close");
	if (address === null || typeof address === "string") {
		throw new Error("Could not allocate a port");
	}
	return address.port;
}

async function fetchSpecification(url: string, child: ReturnType<typeof spawn>): Promise<string> {
	const deadline = Date.now() + startupBudgetMs;
	while (Date.now() < deadline) {
		if (child.exitCode !== null) {
			throw new Error(`The server exited with code ${child.exitCode}`);
		}
		try {
			const response = await fetch(url, { signal: AbortSignal.timeout(deadline - Date.now()) });
			if (response.ok) {
				return await response.text();
			}
		} catch {
			// Retry connection failures until the startup deadline.
		}
		await sleep(1000);
	}
	throw new Error(`The server did not serve ${url} within ${startupBudgetMs / 1000}s`);
}

async function writeSpecification(file: string, yaml: string): Promise<void> {
	if (!yaml.trim()) {
		throw new Error(`The server returned an empty specification for ${file}`);
	}
	await rm(file, { force: true });
	await writeFile(file, yaml);
	const written = await readFile(file);
	console.log(`Wrote ${file} (${written.length} bytes)`);
}

const jar = await executableJar(process.argv.slice(2));
// Both HTTP connectors must be isolated from other worktrees, including the sandbox gateway.
const [port, sandboxPort] = await Promise.all([freePort(), freePort()]);
const child = spawn(
	"java",
	[
		"-jar",
		jar,
		"--spring.profiles.active=specs",
		`--server.port=${port}`,
		`--hephaestus.sandbox.gateway.port=${sandboxPort}`,
		"--management.server.port=0",
	],
	{
		cwd: serverDirectory,
		// The server refuses to start without both keys. The spec run seals nothing, so fixture keys do; the profile
		// files carry none, so no shipped profile can start with a known key.
		env: {
			...process.env,
			// Include the runtime-backed routes without contacting a worker or reusing its credential.
			HEPHAESTUS_RUNTIME_URL: "http://127.0.0.1:1",
			HEPHAESTUS_RUNTIME_PORT: "0",
			HEPHAESTUS_RUNTIME_TOKEN: randomBytes(32).toString("hex"),
			HEPHAESTUS_SECURITY_ENCRYPTION_KEY: "specsFixtureSystemKeyNotForUse01",
			HEPHAESTUS_SECURITY_CREDENTIAL_ENCRYPTION_KEY: "specsFixtureCredentialKeyNotUse1",
		},
		stdio: ["ignore", "inherit", "inherit"],
	},
);
const exited = once(child, "exit");
try {
	const docs = `http://127.0.0.1:${port}/v3/api-docs`;
	await writeSpecification(specification, await fetchSpecification(`${docs}.yaml`, child));
	// SecurityConfig permits a group only as JSON.
	const group = asRecord(
		parseJson(await fetchSpecification(`${docs}/agent-gateway`, child)),
		"agent-gateway",
	);
	await writeSpecification(agentGateway, stringify(group, { lineWidth: 0 }));
} finally {
	child.kill("SIGTERM");
	await Promise.race([exited, sleep(15_000).then(() => child.kill("SIGKILL"))]);
}
