import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { once } from "node:events";
import { mkdtempDisposableSync, writeFileSync } from "node:fs";
import { get, IncomingMessage } from "node:http";
import { tmpdir } from "node:os";
import path from "node:path";
import { execPath, platform } from "node:process";
import { test } from "node:test";
import { setTimeout as delay } from "node:timers/promises";
import { z } from "zod";

// Stands in for workerd: the file of its socket exists some time before it accepts a connection.
// It answers at once and holds its place until the client closes the connection.
const worker = `#!${execPath}
const { writeFileSync, unlinkSync } = require("node:fs");
const file = process.argv.find((a) => a.startsWith("--socket-addr=")).split("unix:")[1];
writeFileSync(file, "");
setTimeout(() => {
	unlinkSync(file);
	require("node:http").createServer((_, res) => { res.writeHead(200); res.write("ready"); }).listen(file);
}, 200);
`;

await test(
	"a workflow waits for its place, and a nested one does not wait for its parent",
	{ timeout: 20_000, skip: platform === "linux" ? false : "prlimit runs only on Linux" },
	async () => {
		using files = mkdtempDisposableSync(path.join(tmpdir(), "supervisor-"));
		const binary = path.join(files.path, "worker");
		writeFileSync(binary, worker, { mode: 0o700 });
		const supervisor = spawn(execPath, ["supervisor.ts"], {
			cwd: path.resolve(import.meta.dirname, ".."),
			stdio: ["ignore", "inherit", "inherit", "ipc"],
			env: { PORT: "0", WORKERD: binary },
		});
		let ended: unknown;
		try {
			const [port] = z
				.tuple([z.int()], z.unknown())
				.parse(await once(supervisor, "message", { signal: AbortSignal.timeout(10_000) }));
			const open = (level: string) => {
				const request = get({ port, host: "127.0.0.1", path: level, agent: false });
				const answered = async () => {
					const [response] = z
						.tuple([z.instanceof(IncomingMessage)])
						.parse(await once(request, "response"));
					assert.equal(response.statusCode, 200);
				};
				return { request, answer: answered() };
			};
			const first = Array.from({ length: 4 }, () => open("/0"));
			await Promise.all(first.map(async ({ answer }) => answer));

			const fifth = open("/0");
			const nested = open("/1");
			await nested.answer;
			const waited = await Promise.race([fifth.answer, delay(500, "waits")]);
			assert.equal(waited, "waits", "Four places are taken");

			first[0]?.request.destroy();
			await fifth.answer;
			for (const { request } of [...first, fifth, nested]) {
				request.destroy();
			}
		} finally {
			supervisor.kill();
			ended = await once(supervisor, "exit");
		}
		assert.deepEqual(ended, [0, null], "It handles the signal itself");
	},
);
