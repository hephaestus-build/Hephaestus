import assert from "node:assert/strict";
import { createHash, randomBytes, randomUUID } from "node:crypto";
import { once } from "node:events";
import { mkdtempDisposableSync, readFileSync, unlinkSync, writeFileSync } from "node:fs";
import { createServer } from "node:http";
import { tmpdir } from "node:os";
import path from "node:path";
import { setTimeout as delay } from "node:timers/promises";
import { z } from "zod";
import { Workers } from "./workers.ts";

const token = randomBytes(32).toString("hex");
const id = randomUUID();
const owner = { kind: "calibration", id };
const calls: string[] = [];
const first = randomUUID();
const second = randomUUID();
const trial = { version: "3", practiceVersion: "8", mode: "full" };
function completion() {
	const n = calls.filter((op) => op === "completions").length;
	if (n === 2 || n === 4) {
		const input = JSON.stringify(n === 2 ? trial : { ...trial, replace: first });
		return {
			index: 0,
			delta: {
				role: "assistant",
				tool_calls: [
					{
						index: 0,
						id: `trial${n}`,
						type: "function",
						function: { name: "trial", arguments: JSON.stringify({ input }) },
					},
				],
			},
			finish_reason: "tool_calls",
		};
	}
	return { index: 0, delta: { role: "assistant", content: "Ready." }, finish_reason: "stop" };
}
await using java = createServer((req, res) => {
	req.resume();
	const op = req.url?.split("/").at(-1);
	if (op === undefined) {
		res.writeHead(400).end();
		return;
	}
	calls.push(op);
	if (op === "completions") {
		const chunk = {
			choices: [completion()],
			usage: { prompt_tokens: 12, completion_tokens: 3 },
		};
		res.writeHead(200, { "content-type": "text/event-stream" });
		res.end(`data: ${JSON.stringify(chunk)}\n\ndata: [DONE]\n\n`);
		return;
	}
	if (
		req.headers["x-runtime-owner"] !== `calibration:${id}` ||
		req.headers["x-runtime-principal"] !== "account:7" ||
		req.headers["x-runtime-audience"] !== "OPERATIONAL"
	) {
		res.writeHead(403).end();
		return;
	}
	let value;
	if (op === "reserve") {
		value = {
			state: "granted",
			lease: "lease",
			expires: new Date(Date.now() + 60_000).toISOString(),
			binding: { id: "instance:17", digest: createHash("sha256").update("test").digest("hex") },
		};
	} else if (op === "dispatch") {
		value = { state: "send" };
	} else if (op === "settle") {
		value = { recorded: true };
	} else if (op === "trial") {
		value = {
			run: calls.filter((name) => name === "trial").length === 1 ? first : second,
			state: "RUNNING",
		};
	} else if (op === "context") {
		value = { state: "RUNNING" };
	} else if (op === "cancel") {
		value = { state: "stopped" };
	}
	if (!value) {
		res.writeHead(403).end();
		return;
	}
	res.end(JSON.stringify({ ok: true, value }));
});
java.listen(0, "127.0.0.1");
await once(java, "listening");
const addr = java.address();
assert.ok(addr !== null && typeof addr === "object");
using disk = mkdtempDisposableSync(path.join(tmpdir(), "calibration-"));
await using workers = new Workers();
const config = `calibration-${id}`;
const file = `dist/${config}.capnp`;
writeFileSync(
	file,
	readFileSync("dist/engine.capnp", "utf8").replace(
		/\(name="provider",network=.*\),/u,
		`(name="provider",external=(address="127.0.0.1:${addr.port}",http=())),`,
	),
);
workers.defer(() => unlinkSync(file));
const open = async () =>
	workers.serve(
		config,
		[`--external-addr=java=127.0.0.1:${addr.port}`, `--directory-path=do-storage=${disk.path}`],
		{
			HEPHAESTUS_RUNTIME_TOKEN: token,
			MODEL_BINDINGS: JSON.stringify({
				"instance:17": { model: "test", url: "https://provider/v1/chat/completions" },
			}),
		},
	);
let host = await open();
async function send(
	op: string,
	body: object,
	key: string,
	principal = "account:7",
	workspace = "17",
) {
	const response = await fetch(`http://127.0.0.1:${host.port}/internal/runtime/${op}`, {
		method: "POST",
		headers: {
			authorization: `Bearer ${token}`,
			"x-runtime-principal": principal,
			"x-runtime-workspace": workspace,
			"x-runtime-owner": `calibration:${id}`,
			"x-runtime-generation": "1",
			"x-runtime-audience": "OPERATIONAL",
			"content-type": "application/json",
		},
		body: JSON.stringify({ op, key, workspace, body }),
	});
	assert.equal(response.status, 200);
	return z.object({ ok: z.boolean(), value: z.unknown().optional() }).parse(await response.json());
}
const event = async (key: string, input: object) =>
	send(
		"event",
		{ to: owner, cause: { source: "admin", id: key, at: new Date().toISOString() }, event: input },
		key,
	);
const inspect = async () => send("inspect", { owner, after: 0 }, id);
const say = { kind: "say", text: "Look at this workflow." };
const opening = { kind: "open", workflow: "example", caseId: randomUUID() };
const opened = await event("one", opening);
assert.ok(opened.ok);
const expected = { ok: true, value: { position: 2 } };
assert.deepEqual(await Promise.all([event("two", say), event("two", say)]), [expected, expected]);
const changed = await event("two", { kind: "say", text: "Changed." });
assert.equal(changed.ok, false);
const stranger = await send("inspect", { owner, after: 0 }, id, "account:8");
assert.equal(stranger.ok, false);
const elsewhere = await send("inspect", { owner, after: 0 }, id, "account:7", "18");
assert.equal(elsewhere.ok, false);
const visible = z.object({
	messages: z.array(
		z.object({
			role: z.string(),
			text: z.string(),
			state: z.string(),
			stoppedRun: z.uuid().optional(),
			newRun: z.uuid().optional(),
		}),
	),
	state: z.string(),
});
async function history() {
	const result = await inspect();
	return visible.parse(result.value);
}
async function until(count: number) {
	let current = await history();
	for (let i = 0; i < 60 && current.messages.length < count; i += 1) {
		await delay(50);
		current = await history();
	}
	return current;
}
const current = await until(2);
assert.deepEqual(calls, ["reserve", "dispatch", "completions", "settle"]);
assert.equal(current.messages.at(-1)?.text, "Ready.");
const stop = await event("three", { kind: "stop" });
assert.ok(stop.ok);
const blocked = await event("four", say);
assert.equal(blocked.ok, false);
const exited = once(host.worker, "exit");
host.worker.kill("SIGKILL");
await exited;
host = await open();
const stopped = await history();
assert.equal(stopped.state, "stopped");
const resume = await event("five", { kind: "resume" });
assert.ok(resume.ok);
const resumed = await history();
assert.equal(resumed.messages.length, 2);
const start = { kind: "say", text: "Try the draft." };
const steer = { kind: "say", text: "Stop this trial and try again." };
await event("six", start);
const running = await until(4);
assert.equal(running.state, "running");
await event("seven", steer);
const replaced = await until(6);
const instruction = replaced.messages.find((message) => message.text === steer.text);
assert.equal(instruction?.state, "replaced");
assert.equal(instruction.stoppedRun, first);
assert.equal(instruction.newRun, second);
await event("eight", { kind: "stop" });
assert.deepEqual(
	calls.filter((op) => op === "trial" || op === "cancel"),
	["trial", "cancel", "trial", "cancel"],
);
const exported = await send("control", { owner, generation: 1, op: "export" }, id);
assert.deepEqual(exported.value, {
	inputs: [
		{ position: 2, text: say.text },
		{ position: 5, text: start.text },
		{ position: 6, text: steer.text },
	],
});
const refusedErase = await send("control", { owner, generation: 1, op: "erase" }, id, "account:8");
assert.equal(refusedErase.ok, false);
const erased = await send("control", { owner, generation: 1, op: "erase" }, id, "system");
assert.ok(erased.ok);
const again = await send("control", { owner, generation: 1, op: "erase" }, id, "system");
assert.deepEqual(again, erased);
const hidden = await inspect();
assert.equal(hidden.ok, false);
const reopen = await event("one", opening);
assert.equal(reopen.ok, false);
