import assert from "node:assert/strict";
import { once } from "node:events";
import { mkdtempDisposableSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { setTimeout as delay } from "node:timers/promises";
import { build } from "esbuild";
import { z } from "zod";
import { Workers, answered } from "./workers.ts";

using disk = mkdtempDisposableSync(path.join(tmpdir(), "recovery-"));
await using workers = new Workers();
const name = "recovery";
await build({
	entryPoints: ["test/recovery-worker.ts"],
	outfile: "dist/recovery.js",
	bundle: true,
	format: "esm",
	platform: "neutral",
	mainFields: ["module", "main"],
	conditions: ["worker", "workerd", "import"],
	external: ["cloudflare:*", "node:*"],
});
writeFileSync(
	"dist/recovery.capnp",
	`using Workerd = import "/workerd.capnp";
const config :Workerd.Config = (
 sockets=[(name="h",address="127.0.0.1:0",http=(),service="app")],
 services=[
  (name="do-storage",disk=(writable=true,path="/state")),
  (name="app",worker=(modules=[(name="recovery.js",esModule=embed "recovery.js")],
   compatibilityDate="2026-12-01",compatibilityFlags=["experimental"],
   durableObjectNamespaces=[(className="Room",uniqueKey="room",enableSql=true),(className="Receiver",uniqueKey="receiver",enableSql=true)],durableObjectStorage=(localDisk="do-storage"),
   bindings=[(name="ROOM",durableObjectNamespace="Room"),(name="RECEIVER",durableObjectNamespace="Receiver")]))
 ]);`,
);
const start = async () => workers.serve(name, [`--directory-path=do-storage=${disk.path}`]);
let host = await start();
async function request(body?: string) {
	const r = await answered(async () =>
		fetch(`http://127.0.0.1:${host.port}/`, body === undefined ? {} : { method: "POST", body }),
	);
	assert.ok(r.ok);
	return r.json();
}
const attempts = z.array(z.object({ task: z.number(), key: z.string() })).default([]);
const state = z.object({ reply: attempts, done: attempts });
async function wait(kind: "reply" | "done", count: number) {
	for (let i = 0; i < 300; i += 1) {
		const current = state.parse(await request());
		if (current[kind].length >= count) {
			return current;
		}
		await delay(50);
	}
	assert.fail(`Missing ${kind} attempt ${count}`);
}
const question = "Did CI pass?";
const [first, second] = await Promise.all([request(question), request(question)]);
assert.equal(typeof first, "number");
assert.equal(first, second);
for (const kind of ["reply", "done"] as const) {
	await wait(kind, 1);
	const exit = once(host.worker, "exit");
	host.worker.kill("SIGKILL");
	await exit;
	host = await start();
	// Poll only the receiver. The alarm must recover the room without a client retry.
	const current = await wait(kind, 2);
	assert.deepEqual(current[kind][0], current[kind][1]);
}
assert.equal(await request(question), first);
assert.equal(await request("Did it fail?"), "conflict");
const final = state.parse(await request());
assert.equal(final.reply.length, 2);
assert.deepEqual(
	final.done,
	Array.from({ length: 2 }, () => ({ key: "question", task: first })),
);
