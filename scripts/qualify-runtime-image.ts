/** Run the same offline probes on the selected digest before and during release. */
import assert from "node:assert/strict";
import { execFileSync, spawn } from "node:child_process";
import { randomUUID } from "node:crypto";
import { once } from "node:events";
import { writeFileSync } from "node:fs";
import { createInterface } from "node:readline";

async function probe() {
	assert.equal(process.getuid?.(), 1000);
	execFileSync(
		"/bin/sh",
		[
			"-c",
			'for tool in npm npx corepack yarn yarnpkg pnpm pnpx; do ! command -v "$tool" || exit 1; done',
		],
		{ stdio: "inherit" },
	);
	execFileSync(process.execPath, ["dist/converter/convert.mjs", "--check-release"], {
		stdio: "inherit",
	});
	const token = randomUUID();
	const engine = spawn(
		"/usr/local/bin/workerd",
		["serve", "--experimental", "-I", "dist", "--control-fd=1", "dist/engine.capnp"],
		{
			env: { HEPHAESTUS_RUNTIME_TOKEN: token, MODEL_BINDINGS: "{}" },
			stdio: ["ignore", "pipe", "inherit"],
		},
	);
	const executor = spawn(process.execPath, ["supervisor.ts"], {
		env: { PORT: "0" },
		stdio: ["ignore", "inherit", "inherit", "ipc"],
	});
	try {
		const signal = AbortSignal.timeout(20_000);
		const [message] = await Promise.all([
			once(executor, "message", { signal }),
			once(createInterface({ input: engine.stdout }), "line", { signal }),
		]);
		const port: unknown = message[0];
		assert.ok(typeof port === "number" && Number.isInteger(port));
		const endpoint = "http://127.0.0.1:8787/internal/runtime/start";
		for (const [authorization, reason] of [
			["", "denied"],
			[`Bearer ${token}`, "invalid"],
		] as const) {
			const response = await fetch(endpoint, { headers: { authorization }, signal });
			assert.deepEqual(await response.json(), { ok: false, reason });
		}

		// The engine answers a local request. The workflow must have no way to reach it.
		const socket = new WebSocket(`ws://127.0.0.1:${port}/`);
		await once(socket, "open", { signal });
		const source = `import { env } from "cloudflare:workers";
			export default async () => {
				if (Object.keys(env ?? {}).length) return "bindings";
				try { await fetch("${endpoint}"); } catch { return "isolated"; }
				return "network";
			}`;
		const pin = {
			work: "work",
			revision: "1",
			asOf: new Date().toISOString(),
			manifest: { id: "fixture", digest: "fixture" },
		};
		const cause = { source: "event", id: "fixture", at: pin.asOf };
		socket.send(
			JSON.stringify({ source, payload: JSON.stringify({ targets: [], pin, cause, root: true }) }),
		);
		// The executor closes the socket when it refuses the payload.
		const events = await Promise.race([
			once(socket, "message", { signal }),
			once(socket, "close", { signal }),
		]);
		const event: unknown = events[0];
		assert.ok(event instanceof MessageEvent && typeof event.data === "string");
		assert.deepEqual(JSON.parse(event.data), { output: JSON.stringify("isolated") });
		socket.close();
	} finally {
		engine.kill();
		executor.kill();
	}
}

if (process.argv[2] === "--probe") {
	await probe();
} else {
	const [image, report] = process.argv.slice(2);
	assert.ok(
		image !== undefined && /^ghcr\.io\/hephaestus-build\/runtime@sha256:[a-f0-9]{64}$/u.test(image),
	);
	assert.ok(report !== undefined && report.length > 0);
	let passed = false;
	try {
		execFileSync(
			"docker",
			[
				"run",
				"--rm",
				"--pull=never",
				"--network=none",
				"--read-only",
				"--cap-drop=ALL",
				"--tmpfs",
				"/tmp",
				"--tmpfs",
				"/state:uid=1000,gid=1000",
				"--volume",
				`${import.meta.filename}:/probe.ts:ro`,
				"--entrypoint",
				"node",
				image,
				"/probe.ts",
				"--probe",
			],
			{ stdio: "inherit", timeout: 60_000 },
		);
		passed = true;
	} finally {
		writeFileSync(report, JSON.stringify({ image, passed }));
	}
}
