import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { once } from "node:events";
import { mkdtemp, rm, writeFile } from "node:fs/promises";
import { createServer } from "node:net";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { claimTurn, parseScript, renderReply, unusedTurns } from "./lib/capacity-script.ts";
import { asArray, asRecord, at } from "./lib/json.ts";

const script = parseScript({
	version: 1,
	turns: [
		{
			id: "review",
			when: { contains: ["Map check", "journey v1"] },
			reply: { content: "candidate" },
		},
		{
			id: "guidance",
			when: { contains: ["team guidance"] },
			times: 2,
			reply: { content: null, toolCalls: [{ name: "write", arguments: { path: "out.json" } }] },
		},
	],
});

await test("a request takes the first turn whose strings it all holds, in file order", () => {
	const used = new Map<string, number>();
	assert.equal(claimTurn(script, used, "Map check of journey v1")?.id, "review");
	assert.equal(claimTurn(script, used, "team guidance for the review")?.toolCall?.name, "write");
	assert.deepEqual(Object.fromEntries(used), { review: 1, guidance: 1 });
});

await test("a turn answers only as often as it says, then the request is unscripted", () => {
	const used = new Map<string, number>();
	assert.equal(claimTurn(script, used, "Map check of journey v1")?.id, "review");
	assert.equal(claimTurn(script, used, "Map check of journey v1"), null);
	assert.equal(claimTurn(script, used, "only Map check"), null);
});

await test("turns the run did not consume are reported", () => {
	const used = new Map([["guidance", 1]]);
	assert.deepEqual(unusedTurns(script, used), ["review", "guidance"]);
	used.set("review", 1).set("guidance", 2);
	assert.deepEqual(unusedTurns(script, used), []);
});

await test("a script that could answer without a scripted reply is refused", () => {
	const turn = { id: "a", when: { contains: ["x"] }, reply: { content: "y" } };
	assert.throws(() => parseScript({ version: 2, turns: [turn] }), /version/u);
	assert.throws(() => parseScript({ version: 1, turns: [turn, turn] }), /unique/u);
	assert.throws(
		() => parseScript({ version: 1, turns: [{ ...turn, when: { contains: [""] } }] }),
		/non-empty/u,
	);
	assert.throws(() => parseScript({ version: 1, turns: [{ ...turn, reply: {} }] }), /content/u);
	assert.throws(() => parseScript({ version: 1, turns: [{ ...turn, times: 0 }] }), /times/u);
	const twoCalls = { content: null, toolCalls: [{ name: "a" }, { name: "b" }] };
	assert.throws(
		() => parseScript({ version: 1, turns: [{ ...turn, reply: twoCalls }] }),
		/one tool call/u,
	);
	assert.throws(
		() => parseScript({ version: 1, turns: [{ ...turn, reply: { content: "{{problem}}" } }] }),
		/no capture/u,
	);
	assert.throws(
		() => parseScript({ version: 1, turns: [{ ...turn, capture: { problem: "(a)(b)" } }] }),
		/exactly one group/u,
	);
	assert.throws(
		() => parseScript({ version: 1, turns: [{ ...turn, capture: { "review-id": "(a)" } }] }),
		/a name is a letter/u,
	);
	assert.throws(
		() => parseScript({ version: 1, turns: [{ ...turn, reply: { content: "see {{ id }}" } }] }),
		/no \{\{name\}\} placeholder/u,
	);
});

await test("a capture from the request fills the reply, and a capture that finds nothing answers nothing", () => {
	const [turn] = parseScript({
		version: 1,
		turns: [
			{
				id: "guidance",
				when: { contains: ["team guidance"] },
				capture: { problem: String.raw`"problemId":"([0-9a-f-]+)"` },
				reply: {
					content: "Look at problem {{problem}}.",
					toolCalls: [
						{ name: "cite", arguments: { problem: "{{problem}}", note: 'say "{{problem}}"' } },
					],
				},
			},
		],
	}).turns;
	assert.ok(turn);
	assert.deepEqual(renderReply(turn, 'team guidance {"problemId":"9f-2a"}'), {
		content: "Look at problem 9f-2a.",
		toolCall: { name: "cite", arguments: { problem: "9f-2a", note: 'say "9f-2a"' } },
	});
	assert.equal(renderReply(turn, "team guidance without a problem"), null);
});

async function freePort(): Promise<number> {
	const server = createServer();
	server.listen(0, "127.0.0.1");
	await once(server, "listening");
	const address = server.address();
	server.close();
	if (address === null || typeof address === "string") {
		throw new TypeError("no port");
	}
	return address.port;
}

await test("the provider answers scripted turns, refuses the rest and serves what it received", async () => {
	const work = await mkdtemp(path.join(tmpdir(), "capacity-script-"));
	const replay = path.join(work, "replay.json");
	const file = path.join(work, "script.json");
	await writeFile(
		replay,
		JSON.stringify({
			provenance: "assumed",
			source: "test",
			samples: [{ ttftMs: 0, durationMs: 0, inputTokens: 1, outputTokens: 1, status: 200 }],
		}),
	);
	await writeFile(
		file,
		JSON.stringify({
			version: 1,
			turns: [
				{ id: "first", when: { contains: ["CANARY-ONE"] }, reply: { content: "scripted answer" } },
				{ id: "never", when: { contains: ["CANARY-TWO"] }, reply: { content: "unused" } },
			],
		}),
	);
	const port = await freePort();
	const provider = spawn(
		process.execPath,
		[
			"scripts/capacity-provider.ts",
			"--replay",
			replay,
			"--tool-mode",
			"script",
			"--script",
			file,
			"--port",
			String(port),
		],
		{ stdio: ["ignore", "ignore", "pipe"] },
	);
	const base = `http://127.0.0.1:${port}`;
	try {
		// The provider reports its start on stderr.
		await once(provider.stderr, "data");
		const ask = async (text: string) =>
			fetch(`${base}/v1/chat/completions`, {
				method: "POST",
				headers: { "content-type": "application/json" },
				body: JSON.stringify({ model: "m", messages: [{ role: "user", content: text }] }),
			});
		const answered = await ask("please CANARY-ONE");
		assert.equal(answered.status, 200);
		const choices = asArray(asRecord(await answered.json(), "completion").choices, "choices");
		assert.equal(at(choices[0], ["message", "content"], "content"), "scripted answer");
		const repeated = await ask("please CANARY-ONE");
		assert.equal(repeated.status, 500);
		const other = await ask("anything else");
		assert.equal(other.status, 500);
		// A model call that never reaches the script still counts against the run.
		const malformed = await fetch(`${base}/v1/chat/completions`, {
			method: "POST",
			body: "not json",
		});
		assert.equal(malformed.status, 400);
		const state = await fetch(`${base}/script`);
		assert.deepEqual(await state.json(), {
			used: { first: 1 },
			unused: ["never"],
			unscripted: 3,
			refused: 1,
			requests: 3,
		});
		const requests = await fetch(`${base}/requests?after=1`);
		const received = asArray(await requests.json(), "requests").map((entry) =>
			asRecord(entry, "request"),
		);
		assert.deepEqual(
			received.map(({ call, turn }) => [call, turn]),
			[
				[2, null],
				[3, null],
			],
		);
		assert.match(String(received[1]?.body), /anything else/u);
	} finally {
		provider.kill("SIGTERM");
		await rm(work, { recursive: true, force: true });
	}
});
