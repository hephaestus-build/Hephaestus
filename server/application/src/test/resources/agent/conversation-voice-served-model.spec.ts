import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { once } from "node:events";
import { createServer } from "node:http";
import { text } from "node:stream/consumers";
import test from "node:test";

import { proxyModels } from "../../../main/resources/agent/turn.ts";
import { ServedModels } from "./conversation-voice/served-model.ts";
import { AGENT_DIR, contextOf } from "./turn-worker.ts";

/** What the endpoint reports for one call: a model name, no name, or a refusal. `tool` asks for a tool, so the turn goes on. */
type Answer = { model?: string; tool?: true } | "refused";

/** An endpoint that gives `answers`, one for each call, and refuses every later call. */
function endpointOf(answers: readonly Answer[]) {
	const rest = [...answers];
	return createServer((request, response) => {
		request.resume();
		const answer = rest.shift();
		if (answer === undefined || answer === "refused") {
			response.writeHead(400).end('{"error":{"message":"refused"}}');
			return;
		}
		response.writeHead(200, { "content-type": "text/event-stream" });
		const { tool, ...named } = answer;
		const call = {
			index: 0,
			id: "call-1",
			type: "function",
			function: { name: "read", arguments: '{"path":"x"}' },
		};
		const choices = [
			tool === true
				? {
						index: 0,
						delta: { role: "assistant", tool_calls: [call] },
						finish_reason: "tool_calls",
					}
				: { index: 0, delta: { role: "assistant", content: "Hi" }, finish_reason: "stop" },
		];
		response.end(
			`data: ${JSON.stringify({ id: "c", object: "chat.completion.chunk", ...named, choices })}\n\ndata: [DONE]\n\n`,
		);
	});
}

/** The served models of one turn whose calls get `answers`, one each, in order. */
async function servedFor(...answers: Answer[]): Promise<string> {
	const server = endpointOf(answers);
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

/** What the voice eval prints for one turn whose calls get `answers`. */
async function printedFor(...answers: Answer[]): Promise<string> {
	const server = endpointOf(answers);
	server.listen(0, "127.0.0.1");
	await once(server, "listening");
	try {
		const address = server.address();
		assert.ok(address !== null && typeof address !== "string");
		const harness = new URL("conversation-voice/harness.ts", import.meta.url).href;
		const child = spawn(
			process.execPath,
			[
				"--experimental-test-module-mocks",
				"--input-type=module",
				"-e",
				`const { ask, turn } = await import(${JSON.stringify(harness)});
await ask("one", turn("Hello")).catch(() => undefined);
process.exit(0);`,
			],
			{
				stdio: ["ignore", "pipe", "inherit"],
				env: {
					...process.env,
					HEPHAESTUS_LIVE_LLM_BASE_URL: `http://127.0.0.1:${address.port}`,
					HEPHAESTUS_LIVE_LLM_API_KEY: "unused",
					HEPHAESTUS_LIVE_LLM_MODEL: "alias",
				},
			},
		);
		return await text(child.stdout);
	} finally {
		server.closeAllConnections();
		server.close();
	}
}

void test("the voice eval prints the served model of a turn, also when the turn fails", async () => {
	assert.match(
		await printedFor({ model: "served-a" }),
		/^eval one servedModel=served-a outputTokens=/mu,
	);
	assert.match(
		await printedFor({ model: "served-a", tool: true }, "refused"),
		/^eval one servedModel=served-a outcome=FAILED$/mu,
	);
});
