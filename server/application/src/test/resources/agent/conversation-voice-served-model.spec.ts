import assert from "node:assert/strict";
import { once } from "node:events";
import { createServer } from "node:http";
import test from "node:test";

import { proxyModels } from "../../../main/resources/agent/turn.ts";
import { ServedModels } from "./conversation-voice/served-model.ts";
import { AGENT_DIR, contextOf } from "./turn-worker.ts";

/** What the endpoint reports for one call: a model name, no name, or a refusal. */
type Answer = { model?: string } | "refused";

/** The served models of one turn whose calls get `answers`, one each, in order. */
async function servedFor(...answers: Answer[]): Promise<string> {
	const rest = [...answers];
	const server = createServer((request, response) => {
		request.resume();
		const answer = rest.shift();
		if (answer === undefined || answer === "refused") {
			response.writeHead(400).end('{"error":{"message":"refused"}}');
			return;
		}
		response.writeHead(200, { "content-type": "text/event-stream" });
		const choices = [
			{ index: 0, delta: { role: "assistant", content: "Hi" }, finish_reason: "stop" },
		];
		response.end(
			`data: ${JSON.stringify({ id: "c", object: "chat.completion.chunk", ...answer, choices })}\n\ndata: [DONE]\n\n`,
		);
	});
	server.listen(0, "127.0.0.1");
	await once(server, "listening");
	try {
		const address = server.address();
		assert.ok(address !== null && typeof address !== "string");
		const served = new ServedModels();
		const { model: turnModel } = contextOf([], "Hello");
		const { modelRuntime, model } = await served.observe(
			proxyModels(`http://127.0.0.1:${address.port}`, AGENT_DIR),
		)({ ...turnModel, modelId: "alias" }, "token");
		for (const answer of answers) {
			const message = await modelRuntime
				.streamSimple(model, {
					messages: [{ role: "user", content: "Hello", timestamp: 0 }],
				})
				.result();
			assert.equal(message.stopReason, answer === "refused" ? "error" : "stop");
		}
		return served.toString();
	} finally {
		server.close();
	}
}

void test("a turn of the voice eval names the models that answered it, never the requested name", async () => {
	assert.equal(await servedFor({ model: "served-a" }, { model: "served-a" }), "served-a");
	assert.equal(await servedFor({ model: "served-b" }, { model: "served-a" }), "served-a,served-b");
	// The endpoint names the requested model itself: that is an answer, not a missing name.
	assert.equal(await servedFor({ model: "alias" }), "alias");
	assert.equal(await servedFor({}), "unknown");
	assert.equal(await servedFor({ model: "served-a" }, {}), "served-a,unknown");
	assert.equal(await servedFor({ model: "served-a" }, "refused"), "served-a");
	assert.equal(await servedFor("refused"), "unknown");
});
