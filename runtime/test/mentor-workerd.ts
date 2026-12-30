import assert from "node:assert/strict";
import { createHash, randomBytes, randomUUID } from "node:crypto";
import { once } from "node:events";
import { mkdtempDisposableSync, readFileSync, writeFileSync, unlinkSync } from "node:fs";
import { createServer } from "node:http";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { setTimeout as delay } from "node:timers/promises";
import { z } from "zod";
import { Workers } from "./workers.ts";

const token = randomBytes(32).toString("hex");
const review = randomUUID(),
	result = randomUUID();
const boardEvents: string[] = [];
const events: string[] = [];
await using workers = new Workers();
using disk = mkdtempDisposableSync(join(tmpdir(), "mentor-test-"));
const server = createServer((req, res) => {
	const op = req.url?.split("/").at(-1) ?? "";
	events.push(op);
	if (req.headers["x-runtime-audience"] === "BOARD") {
		assert.equal(req.headers["x-runtime-review"], review);
		assert.equal(req.headers["x-runtime-result"], result);
		boardEvents.push(op);
	}
	req.resume();
	if (op === "completions") {
		const chunk = {
			id: "one",
			created: 1,
			model: "test",
			object: "chat.completion.chunk",
			choices: [
				{
					index: 0,
					delta: {
						role: "assistant",
						tool_calls: [
							{
								index: 0,
								id: "reply-1",
								type: "function",
								function: {
									name: "reply",
									arguments: JSON.stringify({ text: "Check the saved score." }),
								},
							},
						],
					},
					finish_reason: "tool_calls",
				},
			],
			usage: { prompt_tokens: 120, completion_tokens: 10 },
		};
		res.setHeader("Content-Type", "text/event-stream");
		res.end(`data: ${JSON.stringify(chunk)}\n\ndata: [DONE]\n\n`);
		return;
	}
	const replies = new Map<string, object>([
		[
			"context",
			{
				review,
				result,
				work: "11",
				revision: "2",
				outcome: "passed",
				summary: null,
				explanation: null,
			},
		],
		["profile", { revision: "0", developmentAreas: [], workPreferences: [] }],
		[
			"reserve",
			{
				state: "granted",
				lease: "a",
				expires: "2030-01-01T00:00:00Z",
				binding: { id: "instance:17", digest: createHash("sha256").update("test").digest("hex") },
			},
		],
		["dispatch", { state: "send" }],
		["settle", { recorded: true }],
		["deliver", { state: "confirmed", nativeId: "r" }],
	]);
	res.end(JSON.stringify({ ok: true, value: replies.get(op) }));
});
server.listen(0, "127.0.0.1");
await once(server, "listening");
workers.defer(() => {
	server.closeAllConnections();
	server.close();
});
const address = server.address();
assert.ok(address && typeof address === "object");
const config = "mentor-" + randomUUID();
const path = "dist/" + config + ".capnp";
writeFileSync(
	path,
	readFileSync("dist/engine.capnp", "utf8").replace(
		/\(name="provider",network=.*\),/u,
		`(name="provider",external=(address="127.0.0.1:${address.port}",http=())),`,
	),
);
workers.defer(() => unlinkSync(path));
const host = await workers.serve(
	config,
	[`--external-addr=java=127.0.0.1:${address.port}`, `--directory-path=do-storage=${disk.path}`],
	{
		HEPHAESTUS_RUNTIME_TOKEN: token,
		MODEL_BINDINGS: JSON.stringify({
			"instance:17": { model: "test", url: "https://provider/v1/chat/completions" },
		}),
	},
);
const owner = { kind: "mentor", person: "7" };
async function post(
	op: string,
	key: string,
	body: object,
	workspace = "17",
	principal = "account:7",
	audience = "PERSONAL",
) {
	const response = await fetch("http://127.0.0.1:" + host.port + "/internal/runtime/" + op, {
		method: "POST",
		headers: {
			authorization: "Bearer " + token,
			"x-runtime-workspace": workspace,
			"x-runtime-principal": principal,
			"x-runtime-generation": "1",
			"x-runtime-owner": "mentor:7",
			"x-runtime-audience": audience,
		},
		body: JSON.stringify({ workspace, key, body, op }),
	});
	assert.equal(response.status, 200);
	return response.json();
}
const at = "2026-01-01T00:00:00Z";
const conversation = { kind: "app", id: "main" };
const question = {
	to: owner,
	cause: { source: "app", id: "q", at },
	event: {
		kind: "message",
		message: {
			conversation,
			at,
			nativeId: "q",
			sender: "7",
			revision: "1",
			attachments: [],
			text: "Did the retry work?",
		},
	},
};
assert.deepEqual(await post("event", "q", question), { ok: true, value: { position: 1 } });
assert.deepEqual(await post("event", "q", question), { ok: true, value: { position: 1 } });
const inspect = (workspace = "17") =>
	post(
		"inspect",
		"check",
		{ owner, query: { op: "entries", conversation: "main", size: 5 } },
		workspace,
	);
for (let i = 0; i < 80; i++) {
	if (JSON.stringify(await inspect()).includes("Check the saved score.")) break;
	await delay(50);
}
assert.deepEqual(events, ["profile", "reserve", "dispatch", "completions", "settle", "deliver"]);
assert.match(JSON.stringify(await inspect()), /Check the saved score/u);
const board = {
	to: owner,
	cause: { source: "review", id: result + "/7", at },
	event: { kind: "result", review, result },
};
assert.match(
	JSON.stringify(await post("event", board.cause.id, board, "17", "account:7", "BOARD")),
	/"ok":true/u,
);
for (let i = 0; i < 80 && !boardEvents.includes("deliver"); i++) await delay(50);
assert.deepEqual(boardEvents, ["context", "reserve", "dispatch", "settle", "deliver"]);
assert.doesNotMatch(JSON.stringify(await inspect()), /board:/u);

assert.doesNotMatch(JSON.stringify(await inspect("18")), /score|retry/u);
assert.match(
	JSON.stringify(
		await post("event", "remove", {
			to: owner,
			cause: { source: "app", id: "remove", at },
			event: { kind: "mark", conversation: "main", message: "q", op: "erase" },
		}),
	),
	/"ok":true/u,
);
assert.doesNotMatch(JSON.stringify(await inspect()), /score|retry/u);

const roomId = randomUUID();
const original = {
	workspace: "18",
	person: "7",
	at,
	id: roomId,
	type: "room",
	parent: null,
	fork: null,
	epoch: "1",
	read: at,
	cleared: null,
	active: at,
	team: null,
	user: null,
	channel: null,
};
const imported = { owner, generation: 1, op: "import", ordinal: 0, previous: "", row: original };
assert.match(JSON.stringify(await post("control", "0", imported, "18")), /"ok":false/u);
const transfer = (row: object | null, ordinal: number, previous: string) =>
	post("control", String(ordinal), { ...imported, row, ordinal, previous }, "18", "system");
const receipt = z.object({
	ok: z.literal(true),
	value: z.object({ count: z.int(), digest: z.string() }),
});
const first = receipt.parse(await transfer(original, 0, ""));
assert.deepEqual(receipt.parse(await transfer(original, 0, "")), first);
const archived = {
	type: "entry",
	workspace: "18",
	person: "7",
	id: randomUUID(),
	at,
	conversation: roomId,
	surface: "APP",
	request: null,
	basis: null,
	kind: "ANSWER",
	seq: "1",
	revision: "3",
	edited: null,
	redacted: null,
	vote: "HELPFUL",
	turn: null,
	native: null,
	channel: null,
	team: null,
	words: "Archived answer",
	payload: null,
};
const second = receipt.parse(await transfer(archived, 1, first.value.digest));
assert.deepEqual(receipt.parse(await transfer(null, 2, second.value.digest)), second);
assert.match(JSON.stringify(await inspect("18")), /Archived answer/u);
assert.match(JSON.stringify(await inspect("18")), /"vote":"up"/u);
assert.doesNotMatch(JSON.stringify(await inspect()), /Archived answer/u);
