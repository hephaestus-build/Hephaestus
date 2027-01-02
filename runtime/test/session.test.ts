import assert from "node:assert/strict";
import { mkdtemp, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import test from "node:test";
import { createRegistry, defineExtension, defineTool, Harness } from "@earendil-works/pi-durable";
import { openNodeSqliteStorage } from "@earendil-works/pi-durable/storage/sqlite/node";
import { obj } from "@earendil-works/pi-schema";
import {
	conversation,
	cx,
	requested,
	sessionModels,
} from "#src/mentoring/sessions/session/index.ts";
import { character } from "#src/mentoring/sessions/session/tools.ts";
import { address, envelope } from "#src/mentoring/sessions/session/wire.ts";

await test("an address identifies one item or one account in its workspace", () => {
	for (const value of ["shared:42", "personal:17/7"]) {
		assert.equal(address.parse(value), value);
	}
	for (const value of [
		"work:42",
		"place:1",
		"workspace:17",
		"shared:",
		"personal:7",
		"personal:17/0",
	]) {
		assert.ok(!address.safeParse(value).success);
	}
});

await test("a note can identify a message independently of its item revision", () => {
	const at = "2026-04-04T12:00:00Z";
	const note = {
		to: "shared:42",
		at,
		cause: { source: "event", id: crypto.randomUUID(), at, root: "event" },
		body: {
			kind: "wake",
			cause: "event",
			item: "42",
			seen: 1,
			effect: "NOTE",
			message: "13",
			thread: "11",
			version: "head",
			findings: [],
			messagePartType: "comment",
			messagePartKey: "11",
			messageVersion: "comment-v5",
		},
	};
	assert.deepEqual(envelope.parse(note), note);
});

await test("every conversation has the help lines in both languages, without a link that a shared answer may not send", () => {
	const replies = character.match(/^To an? (?:English|German) message: ".+"$/gmu) ?? [];
	assert.equal(replies.length, 2);
	for (const reply of replies) {
		for (const help of ["0800 111 0 111", "116 123", "findahelpline.com", "112"]) {
			assert.ok(reply.includes(help), `${help} is missing: ${reply}`);
		}
		assert.doesNotMatch(reply, /https?:|www\./u);
	}
});

await test("the session resumes the same room and meters each turn independently", async (t) => {
	const calls: string[] = [];
	const tools: boolean[] = [];
	const models = sessionModels("personal", async (request, call, _model, context) => {
		calls.push(call);
		tools.push(requested(context).tools);
		assert.equal(request.method, "POST");
		const chunk = {
			choices: [{ index: 0, delta: { role: "assistant", content: "Done" }, finish_reason: "stop" }],
		};
		return new Response(`data: ${JSON.stringify(chunk)}\n\ndata: [DONE]\n\n`, {
			headers: { "content-type": "text/event-stream" },
		});
	});
	const dir = await mkdtemp(path.join(tmpdir(), "pi-test-"));
	t.after(async () => rm(dir, { recursive: true, force: true }));
	const open = async () => openNodeSqliteStorage(path.join(dir, "session.db"));
	const options = { models, registry: createRegistry(), settings: { retry: { enabled: false } } };
	const first = await Harness.open(await open(), options, cx);
	const room = await conversation(first, undefined, "Help.", "personal");
	const ask = async (target: typeof room, requestId: string) => {
		const submission = await target.submit(
			{ type: "input", content: "Check again.", requestId },
			cx,
		);
		const completed = await submission.wait(cx);
		assert.equal(completed.status, "done");
	};
	await ask(room, "one");
	await first.close(cx);
	const second = await Harness.open(await open(), options, cx);
	const reopened = await conversation(second, room.id, "Help.", "personal");
	await ask(reopened, "one");
	await ask(reopened, "two");
	assert.equal(calls.length, 2);
	assert.notEqual(calls[0], calls[1]);
	const look = defineTool({
		name: "look",
		description: "Look.",
		parameters: obj({}),
		replay: "safe",
		execute: async () => ({ output: [] }),
	});
	options.registry.install(defineExtension({ name: "looks", tools: [look] }));
	await ask(reopened, "three");
	assert.deepEqual(tools, [false, false, true]);
	await second.close(cx);
});
