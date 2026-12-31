import assert from "node:assert/strict";
import { createHash, randomBytes, randomUUID } from "node:crypto";
import { once } from "node:events";
import { mkdtempDisposableSync, readFileSync, unlinkSync, writeFileSync } from "node:fs";
import { createServer, type IncomingMessage, type ServerResponse } from "node:http";
import { tmpdir } from "node:os";
import path from "node:path";
import { setTimeout as delay } from "node:timers/promises";
import { z } from "zod";
import { Workers } from "./workers.ts";

const token = randomBytes(32).toString("hex");
const calls: string[] = [];
const records: unknown[] = [];
// What the provider answers next, and whether the pool has room.
let provider: "answer" | "length" | "lost" = "answer";
let room = true;
let binding = "instance:3";
// The scope of the run that calls now.
let scope = "instance";
let recorded = Promise.withResolvers<null>();
const failures: unknown[] = [];

const asked = createHash("sha256").update("Write a title.\nThe page is empty.").digest("hex");
const callback = z.object({ op: z.string(), workspace: z.string(), body: z.unknown() });
function answer(op: string, body: unknown) {
	switch (op) {
		case "reserve": {
			return room
				? {
						state: "granted",
						lease: "lease",
						expires: new Date(Date.now() + 60_000).toISOString(),
						binding: {
							id: binding,
							digest: createHash("sha256").update("test").digest("hex"),
						},
						maxOutput: 1500,
					}
				: { state: "waiting", retryAt: new Date(Date.now() + 60_000).toISOString() };
		}
		case "dispatch": {
			return { state: "send" };
		}
		case "settle": {
			return { recorded: true };
		}
		case "record": {
			records.push(body);
			recorded.resolve(null);
			return { position: 1 };
		}
		default: {
			return assert.fail(`A text run must not call ${op}`);
		}
	}
}
function complete(raw: string, res: ServerResponse) {
	const { messages } = z.object({ messages: z.unknown() }).parse(JSON.parse(raw));
	assert.deepEqual(messages, [
		{ role: "system", content: "Write a title." },
		{ role: "user", content: "The page is empty." },
	]);
	if (provider === "lost") {
		provider = "answer";
		res.writeHead(500).end();
		return;
	}
	res.end(
		JSON.stringify({
			choices: [
				{
					finish_reason: provider === "length" ? "length" : "stop",
					message: { content: "The page stays empty" },
				},
			],
			usage: { prompt_tokens: 12, completion_tokens: 4 },
		}),
	);
}
async function handle(req: IncomingMessage, res: ServerResponse) {
	try {
		let raw = "";
		for await (const part of req) {
			raw += part;
		}
		res.setHeader("content-type", "application/json");
		if (req.url === "/v1/chat/completions") {
			calls.push("model");
			complete(raw, res);
			return;
		}
		const { op, workspace, body } = callback.parse(JSON.parse(raw));
		assert.equal(workspace, scope);
		assert.equal(req.headers["x-runtime-principal"], "system");
		calls.push(op);
		res.end(JSON.stringify({ ok: true, value: answer(op, body) }));
	} catch (error) {
		failures.push(error);
		recorded.resolve(null);
		res.destroy();
	}
}
await using server = createServer((req, res) => {
	void handle(req, res);
});
server.listen(0, "127.0.0.1");
await once(server, "listening");
const address = server.address();
assert.ok(address !== null && typeof address === "object");
await using workers = new Workers();
using disk = mkdtempDisposableSync(path.join(tmpdir(), "text-state-"));
const config = `text-${randomUUID()}`;
writeFileSync(
	`dist/${config}.capnp`,
	readFileSync("dist/engine.capnp", "utf8").replace(
		/\(name="provider",network=.*\),/u,
		`(name="provider",external=(address="127.0.0.1:${address.port}",http=())),`,
	),
);
workers.defer(() => unlinkSync(`dist/${config}.capnp`));
const { port } = await workers.serve(
	config,
	[`--external-addr=java=127.0.0.1:${address.port}`, `--directory-path=do-storage=${disk.path}`],
	{
		HEPHAESTUS_RUNTIME_TOKEN: token,
		MODEL_BINDINGS: JSON.stringify({
			"instance:3": { model: "test", url: "https://provider/v1/chat/completions" },
			"17/workspace:3": { model: "test", url: "https://provider/v1/chat/completions" },
		}),
	},
);
async function post(
	op: "start" | "control" | "event",
	run: string,
	body: object,
	{ workspace = "instance", principal = "system", key = run } = {},
) {
	const response = await fetch(`http://127.0.0.1:${port}/internal/runtime/${op}`, {
		method: "POST",
		headers: {
			"content-type": "application/json",
			authorization: `Bearer ${token}`,
			"x-runtime-workspace": workspace,
			"x-runtime-generation": "1",
			"x-runtime-principal": principal,
			"x-runtime-owner": `run:${run}`,
			"x-runtime-audience": "OPERATIONAL",
			"x-runtime-thread": "thread",
			"x-runtime-author": "author",
		},
		body: JSON.stringify({ op, workspace, key, body }),
	});
	return response.json();
}
const text = (run: string, seconds = 60) => ({
	mode: "text",
	run,
	system: "Write a title.",
	prompt: "The page is empty.",
	deadline: new Date(Date.now() + seconds * 1000).toISOString(),
});
const control = async (run: string, op: string) =>
	post(
		"control",
		run,
		{ owner: { kind: "run", id: run }, generation: 1, op },
		{ workspace: scope },
	);
const state = (value: string) => ({ ok: true, value: { state: value } });
const denied = { ok: false, reason: "denied" };
async function settled(run: string, expected: string) {
	await Promise.race([recorded.promise, delay(20_000, undefined, { ref: false })]);
	assert.deepEqual(failures, []);
	for (let n = 0; n < 50; n += 1) {
		const now = await control(run, "status");
		if (JSON.stringify(now) === JSON.stringify(state(expected))) {
			return;
		}
		await delay(100);
	}
	assert.fail(`The run did not end as ${expected}`);
}
async function begin(run: string, body: object = text(run), workspace = "instance") {
	scope = workspace;
	calls.length = 0;
	records.length = 0;
	recorded = Promise.withResolvers<null>();
	assert.deepEqual(await post("start", run, body, { workspace }), state("queued"));
}

// The scope of the instance admits a text run only, and only the system asks for a text run.
const refusedRun = randomUUID();
const pin = {
	work: "work",
	revision: "revision",
	asOf: "2026-01-01T00:00:00Z",
	manifest: { id: "m", digest: "m" },
};
const review = {
	mode: "official",
	run: refusedRun,
	review: "rv",
	version: { id: "v", workflow: "w", digest: "0".repeat(64) },
	dependencies: [],
	roles: { id: "roles", digest: "d" },
	pin,
	cause: { source: "event", id: "e1", at: "2026-01-01T00:00:00Z" },
	targets: [
		{
			id: "a",
			practice: {
				key: "p",
				version: "1",
				name: "P",
				text: "Look.",
				whatCountsHere: "",
				required: [],
			},
			about: { kind: "work" },
			problems: [],
		},
	],
};
assert.deepEqual(await post("start", refusedRun, review), denied);
for (const workspace of ["instance", "17"]) {
	assert.deepEqual(
		await post("start", refusedRun, text(refusedRun), { workspace, principal: "account:7" }),
		denied,
	);
}

const done = randomUUID();
const body = text(done);
await begin(done, body);
await settled(done, "finished");
assert.deepEqual(calls, ["reserve", "dispatch", "model", "settle", "record"]);
assert.deepEqual(records, [
	{ run: done, position: 1, kind: "text", asked, state: "finished", text: "The page stays empty" },
]);
assert.deepEqual(await post("start", done, body), state("finished"));
const event = {
	cause: { id: "reply", source: "work", at: "2026-02-01T00:00:00Z" },
	to: { kind: "run", id: done },
	event: { kind: "reply", pin: { ...pin, asOf: "2026-02-01T00:00:00Z" } },
};
assert.deepEqual(await post("event", done, event, { key: "reply" }), denied);
assert.deepEqual(await control(done, "erase"), state("absent"));
assert.deepEqual(await post("start", done, body), { ok: false, reason: "gone" });

// A run of a workspace calls back in its own workspace, and the model of that workspace answers it.
const own = `text:${randomUUID()}:1`;
binding = "workspace:3";
await begin(own, text(own), "17");
await settled(own, "finished");
assert.deepEqual(calls, ["reserve", "dispatch", "model", "settle", "record"]);
assert.deepEqual(await control(own, "erase"), state("absent"));
binding = "instance:3";
scope = "instance";

const lost = randomUUID();
provider = "lost";
await begin(lost);
await settled(lost, "finished");
assert.equal(calls.filter((call) => call === "model").length, 2, "A lost answer asks again");

const long = randomUUID();
provider = "length";
await begin(long);
await settled(long, "failed");
assert.deepEqual(records, [
	{ run: long, position: 1, kind: "text", asked, state: "failed", reason: "ANSWER_TOO_LONG" },
]);

// A full pool holds the run until its deadline, not for the minute that the pool names.
const late = randomUUID();
room = false;
await begin(late, text(late, 2));
await settled(late, "failed");
assert.deepEqual(records, [
	{ run: late, position: 1, kind: "text", asked, state: "failed", reason: "TIME_LIMIT" },
]);
assert.ok(!calls.includes("model"));

const stopped = randomUUID();
await begin(stopped, text(stopped, 3));
assert.deepEqual(await control(stopped, "stop"), state("canceled"));
await delay(4000);
assert.deepEqual(records, [], "Java already ended a stopped run");
assert.deepEqual(failures, []);
