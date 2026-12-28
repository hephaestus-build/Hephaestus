import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { once } from "node:events";
import { mkdtemp, rm, writeFile } from "node:fs/promises";
import { createServer } from "node:net";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { CapacityEvents } from "./lib/capacity-events.ts";
import {
	claimReplayTool,
	logicalReplayKey,
	parseReplay,
	replaySample,
	ROLL_CALL_LIMIT,
	ROLL_BRIEF,
	ROLL_ECHO,
	ROLL_HOLD,
	rollStep,
	seenCounts,
	sensitivityGrid,
} from "./lib/capacity-replay.ts";
import { asArray, asRecord, at } from "./lib/json.ts";

await test("the sensitivity grid preserves all 27 distinct assumption combinations", () => {
	const grid = sensitivityGrid();
	assert.equal(grid.length, 27);
	assert.equal(new Set(grid.map((row) => row.name)).size, 27);
	for (const row of grid) {
		const parsed = parseReplay(row);
		assert.equal(parsed.provenance, "assumed");
		assert.equal(parsed.samples.length, 100);
		const percent = Number(row.name.split("-").at(-1));
		assert.equal(parsed.samples.filter((sample) => sample.status === 429).length, percent);
	}
});

await test("logical replay is stable across request IDs, history order and run labels", () => {
	const old = "capacity-replay:old-run:7:2";
	assert.equal(
		logicalReplayKey(
			`${old} capacity-replay:first-run:3:1 capacity-replay:first-run:3:0`,
			"first-run",
		),
		"3:1",
	);
	assert.equal(
		logicalReplayKey("capacity-replay:second-run:3:0 capacity-replay:second-run:3:1", "second-run"),
		"3:1",
	);
	assert.equal(logicalReplayKey(old, "first-run"), null);
	assert.equal(
		logicalReplayKey("capacity-replay:first-run:3:1 capacity-replay:first-run:4:1", "first-run"),
		null,
	);
});

await test("replay follows content across reordered arrivals", () => {
	const { samples } = parseReplay(sensitivityGrid()[0]);
	const keys = ["synthetic-call-a", "synthetic-call-b", "synthetic-call-c"];
	const expected = new Map(keys.map((key) => [key, replaySample(samples, key)]));
	for (const key of keys.toReversed()) {
		assert.deepEqual(replaySample(samples, key), expected.get(key));
	}
});

await test("missing or impossible measurements cannot become a replay", () => {
	const sample = { ttftMs: 100, durationMs: 200, inputTokens: 1, outputTokens: 2, status: 200 };
	const document = { provenance: "measured", source: "synthetic fixture", samples: [sample] };
	for (const samples of [
		[],
		[{ ...sample, ttftMs: null }],
		[{ ...sample, durationMs: 20 }],
		[{ ...sample, status: 503 }],
		[{ ...sample, outputTokens: -1 }],
	]) {
		assert.throws(() => parseReplay({ ...document, samples }));
	}
	assert.throws(() => parseReplay({ ...document, provenance: "estimated" }));
	assert.throws(() => parseReplay({ ...document, source: "" }));
});

await test("SSE observation preserves split UTF-8 and excludes heartbeats", () => {
	const events = new CapacityEvents();
	const result: [string, string][] = [];
	const raw = new TextEncoder().encode(
		': ping\r\n\r\nevent: turn\r\ndata: {"text":"é"}\r\ndata: second\r\n\r\n',
	);
	for (const byte of raw) {
		events.push(Uint8Array.of(byte), (event, data) => {
			result.push([event, data]);
		});
	}
	assert.deepEqual(result, [["turn", '{"text":"é"}\nsecond']]);
});

await test("the synthetic provider ends after one tool call even when the client restates its user prompt", () => {
	const sent = new Set<string>();
	assert.equal(claimReplayTool(sent, "synthetic-turn-a"), true);
	assert.equal(claimReplayTool(sent, "synthetic-turn-a"), false);
	assert.equal(claimReplayTool(sent, "synthetic-turn-b"), true);
});

await test("the turn-roll script runs bash after each result until its release, then repeats each output", () => {
	// As the loop sends them: the stored messages, then the turn's situation, which it never stores.
	const situation = { role: "user", content: [{ type: "text", text: "<situation>\nNow: Mon." }] };
	const history = [
		{ role: "user", content: "An earlier question." },
		{ role: "tool", content: "rolled-9\n" },
		{ role: "user", content: "Run the turn-roll command." },
	];
	assert.deepEqual(rollStep([...history, situation], false), {
		command: "sleep 30; echo rolled-1",
	});
	const ran = [
		...history,
		{ role: "assistant", content: "Running the command." },
		{ role: "tool", content: "rolled-1\n" },
		{ role: "assistant", content: "Running the command." },
		{ role: "tool", content: [{ type: "text", text: "rolled-2\n" }] },
	];
	assert.deepEqual(rollStep([...ran, situation], false), { command: "sleep 30; echo rolled-3" });
	assert.deepEqual(rollStep([...ran, situation], true), {
		text: "The commands printed: rolled-1 rolled-2.",
	});
	const timedOut = [...history, { role: "tool", content: "Command timed out after 60 seconds" }];
	assert.deepEqual(rollStep([...timedOut, situation], true), { text: "The commands printed: ." });
	const limit = [
		...history,
		...Array.from({ length: ROLL_CALL_LIMIT }, (_, index) => ({
			role: "tool",
			content: `rolled-${index + 1}`,
		})),
	];
	assert.ok("text" in rollStep([...limit, situation], false));
});

await test("the roll fake counts the kept requests that contain a text, and needs a text", () => {
	const bodies = [
		'{"messages":["Pin removal-drill-1"]}',
		'{"messages":["Other"]}',
		"removal-drill-1 again",
	];
	assert.deepEqual(seenCounts(bodies, "removal-drill-1"), { requests: 3, containing: 2 });
	assert.deepEqual(seenCounts([], "removal-drill-1"), { requests: 0, containing: 0 });
	assert.throws(() => seenCounts(bodies, ""), /needs a text/u);
});

await test("the roll fake gives a brief question a shorter command", () => {
	const messages = [{ role: "user", content: `${ROLL_BRIEF}Run the command.` }];
	assert.deepEqual(rollStep(messages, false), { command: "sleep 12; echo rolled-1" });
});

await test("the released roll fake still holds the turn of a question that asks for it, and writes it to a file", () => {
	const messages = [{ role: "user", content: `${ROLL_HOLD}Is it Ada's tag?` }];
	assert.deepEqual(rollStep(messages, true), {
		command: String.raw`echo 'Is it Ada'\''s tag?' > note.txt; sleep 30; echo rolled-1`,
	});
});

await test("the released roll fake answers an echo question with its text, as an answer can quote a question", () => {
	const situation = { role: "user", content: [{ type: "text", text: "<situation>\nNow: Mon." }] };
	const asked = [
		{ role: "user", content: `${ROLL_ECHO}Pin the image by removal-drill-1.` },
		situation,
	];
	assert.deepEqual(rollStep(asked, true), { text: "Pin the image by removal-drill-1." });
	// Before its release the fake still runs the command, whatever the question.
	assert.deepEqual(rollStep(asked, false), { command: "sleep 30; echo rolled-1" });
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

/** Runs `body` against the provider in `mode`. */
async function withProvider(mode: string, body: (base: string) => Promise<void>): Promise<void> {
	const work = await mkdtemp(path.join(tmpdir(), "capacity-provider-"));
	const replay = path.join(work, "replay.json");
	await writeFile(
		replay,
		JSON.stringify({
			provenance: "assumed",
			source: "test",
			samples: [{ ttftMs: 0, durationMs: 0, inputTokens: 1, outputTokens: 1, status: 200 }],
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
			mode,
			"--port",
			String(port),
		],
		{ stdio: ["ignore", "ignore", "pipe"] },
	);
	try {
		// The provider reports its start on stderr.
		await once(provider.stderr, "data");
		await body(`http://127.0.0.1:${port}`);
	} finally {
		provider.kill("SIGTERM");
		await rm(work, { recursive: true, force: true });
	}
}

await test("the roll fake asks for commands until its release, and again after a hold", async () => {
	await withProvider("roll", async (base) => {
		const finish = async () => {
			const response = await fetch(`${base}/v1/chat/completions`, {
				method: "POST",
				body: JSON.stringify({
					model: "m",
					messages: [{ role: "user", content: "Run the turn-roll command." }],
					tools: [{ type: "function", function: { name: "bash" } }],
				}),
			});
			const choices = asArray(asRecord(await response.json(), "completion").choices, "choices");
			return at(choices[0], ["finish_reason"], "finish reason");
		};
		const control = async (to: string) => {
			const response = await fetch(`${base}/${to}`, { method: "POST" });
			return response.status;
		};
		assert.equal(await finish(), "tool_calls");
		assert.equal(await control("release"), 204);
		assert.equal(await finish(), "stop");
		assert.equal(await control("hold"), 204);
		assert.equal(await finish(), "tool_calls");
	});
});
