/**
 * What the person who runs a server does with it: stop it, start it, back up its database, and restore a backup. The
 * test starts the server with its own environment, so the environment must hold the configuration of the server.
 */
import { strict as assert } from "node:assert";
import { spawn, spawnSync } from "node:child_process";
import { once } from "node:events";
import { openSync } from "node:fs";
import { setTimeout as sleep } from "node:timers/promises";

import { asString } from "../../lib/json.ts";
import { SERVER_URL } from "../server.ts";

const env = (name: string) => asString(process.env[name], name);

function alive(pid: number): boolean {
	try {
		process.kill(pid, 0);
		return true;
	} catch {
		return false;
	}
}

/** Stops a server as its platform does, or kills it, and waits until it has ended. */
export async function stopServer(pid: number, signal: "SIGTERM" | "SIGKILL"): Promise<void> {
	process.kill(pid, signal);
	const deadline = Date.now() + 40_000;
	while (alive(pid)) {
		assert.ok(Date.now() < deadline, "the server did not stop");
		await sleep(100);
	}
}

/** Starts the server, waits until it is ready, and returns its process ID. */
export async function startServer(changes: Readonly<Record<string, string>> = {}): Promise<number> {
	const log = openSync(env("E2E_SERVER_LOG"), "a");
	const server = spawn("java", ["-jar", env("E2E_SERVER_JAR")], {
		env: { ...process.env, ...changes },
		stdio: ["ignore", log, log],
	});
	await once(server, "spawn");
	const deadline = Date.now() + 120_000;
	try {
		for (;;) {
			assert.equal(server.exitCode, null, "the server ended before it was ready");
			const ready = await fetch(`${SERVER_URL}/readyz`, {
				signal: AbortSignal.timeout(5000),
			}).catch(() => undefined);
			if (ready?.ok === true) {
				return Number(server.pid);
			}
			assert.ok(Date.now() < deadline, "the server did not get ready");
			await sleep(250);
		}
	} catch (error) {
		// A server that nobody stops would keep this process open.
		server.kill("SIGKILL");
		throw error;
	}
}

/** Runs a program of the database's own container. */
function inDatabase(command: readonly string[], input?: Buffer): Buffer {
	const { status, stdout, stderr } = spawnSync(
		"docker",
		["compose", "-f", "server/compose.yaml", "exec", "-T", "postgres", ...command],
		{ input, maxBuffer: 1_000_000_000 },
	);
	assert.equal(status, 0, `${String(command[0])}: ${stderr.toString("utf8")}`);
	return stdout;
}

export const backUp = () => inDatabase(["pg_dump", "-U", "root", "-Fc", "hephaestus"]);

/** Puts the backup in the place of the database. No server may run. */
export function restore(backup: Buffer): void {
	const statements = [
		"DROP DATABASE hephaestus WITH (FORCE)",
		"CREATE DATABASE hephaestus OWNER hephaestus_owner",
	].flatMap((statement) => ["-c", statement]);
	inDatabase(["psql", "-v", "ON_ERROR_STOP=1", "-U", "root", "-d", "postgres", ...statements]);
	inDatabase(["pg_restore", "-U", "root", "--single-transaction", "-d", "hephaestus"], backup);
}
