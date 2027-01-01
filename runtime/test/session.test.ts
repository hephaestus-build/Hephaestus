import assert from "node:assert/strict";
import { mkdtemp, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import test from "node:test";
import { createRegistry, Harness } from "@earendil-works/pi-durable";
import { openNodeSqliteStorage } from "@earendil-works/pi-durable/storage/sqlite/node";
import { conversation, cx, sessionModels } from "#src/session/index.ts";
import { address } from "#src/session/wire.ts";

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

await test("the session resumes the same room and meters each turn independently", async (t) => {
	const calls: string[] = [];
	const models = sessionModels("personal", async (request, call) => {
		calls.push(call);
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
	await second.close(cx);
});
