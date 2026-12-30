import assert from "node:assert/strict";
import { test } from "node:test";
import { investigate } from "#src/investigate.ts";
import { purchase, invocation } from "#src/models.ts";
import { sha } from "#src/transport.ts";

const endpoint = { model: "judge", url: "https://provider.invalid/v1/chat/completions" };
const config = JSON.stringify({ "17/workspace:11": endpoint });
const grant = {
	expires: "2099-01-01T00:00:00Z",
	binding: { id: "workspace:11", digest: await sha("judge") },
};
const messages = [{ role: "user", content: "input" }] as const;
const dispatch = async () => ({ ok: true, value: { state: "send" } });
void test("a bound answer tool uses the review schema and corrects one invalid call in place", async () => {
	const bindings = JSON.stringify({ "17/workspace:11": { ...endpoint, answerTool: true } });
	const sent: string[] = [];
	const valid = { kind: "unchecked", reason: "UNAVAILABLE" };
	const result = await investigate(
		{ prompt: "Check.", format: "answer", schema: {}, tools: false },
		[],
		async () => assert.fail("unexpected read"),
		async (turns, index, _retry, tool) => {
			const outcome = await purchase(
				bindings,
				"17",
				grant,
				turns,
				dispatch,
				async (_url, init) => {
					assert.ok(typeof init.body === "string");
					sent.push(init.body);
					const args = JSON.stringify(index === 0 ? { kind: "result" } : valid);
					return Response.json({
						choices: [
							{
								finish_reason: index === 0 ? "stop" : "tool_calls",
								message: {
									content: null,
									tool_calls: [
										{ type: "function", function: { name: "respond", arguments: args } },
									],
								},
							},
						],
						usage: { prompt_tokens: 32, completion_tokens: 12 },
					});
				},
				false,
				tool,
			);
			assert.equal(outcome.state, "usable");
			return outcome.answer;
		},
	);
	assert.deepEqual(result.value, valid);
	assert.equal(sent.length, 2);
	for (const request of sent) {
		assert.match(request, /"tool_choice":\{"type":"function","function":\{"name":"respond"\}\}/u);
		assert.match(request, /"maxLength":160/u);
		assert.match(request, /"temperature":0\.2/u);
		assert.doesNotMatch(request, /"op":\{"type":"string","const":"read"/u);
	}
	assert.match(sent[1] ?? "", /judgment/u);
});
const packet = (finish_reason: string) =>
	Response.json({
		choices: [{ finish_reason, message: { content: "{}" } }],
		usage: { prompt_tokens: 5, completion_tokens: 2, prompt_tokens_details: { cached_tokens: 3 } },
	});
void test("a missing or mismatched workspace binding never dispatches", async () => {
	let dispatches = 0;
	const denied = async () => {
		dispatches += 1;
		throw new Error("Invalid response");
	};
	for (const [workspace, binding] of [
		["18", config],
		["17", "{}"],
		["17", "malformed"],
		["17", config.replace("judge", "wrong")],
	] as const) {
		const outcome = await purchase(binding, workspace, grant, messages, denied, denied);
		assert.equal(outcome.state, "refused");
	}
	assert.equal(dispatches, 0);
});
void test("uncertain dispatch, reconcile and a cut response never produce a second request or a usable answer", async () => {
	let sends = 0;
	const cut = async () => {
		sends += 1;
		return new Response("{");
	};
	for (const permission of [
		async () => {
			throw new Error("Invalid response");
		},
		async () => ({ ok: true, value: { state: "reconcile" } }),
		dispatch,
	]) {
		const result = await purchase(config, "17", grant, messages, permission, cut);
		assert.equal(result.state, "uncertain");
	}
	assert.equal(sends, 1);
});
void test("a provider status without a usage receipt leaves the purchase uncertain", async () => {
	for (const status of [400, 401, 408, 500]) {
		const result = await purchase(
			config,
			"17",
			grant,
			messages,
			dispatch,
			async () => new Response(null, { status }),
		);
		assert.deepEqual(result, { state: "uncertain", reason: "UNCERTAIN" });
	}
});
void test("provider overload pauses the pool but leaves the charge uncertain", async () => {
	for (const [status, delay, cooldownMs] of [
		[429, "17", 17_000],
		[503, "not a duration", 5000],
		[529, "0", 1],
		[429, "99999999999", 2_147_483_647],
	] as const) {
		const result = await purchase(
			config,
			"17",
			grant,
			messages,
			dispatch,
			async () => new Response(null, { status, headers: { "Retry-After": delay } }),
		);
		assert.deepEqual(result, { state: "uncertain", reason: "UNCERTAIN", cooldownMs });
	}
});
void test("truncated output is charged but cannot reach the workflow", async () => {
	const failed = await purchase(config, "17", grant, messages, dispatch, async () =>
		packet("length"),
	);
	assert.equal(failed.state, "failed");
	assert.ok(!("answer" in failed));
	assert.equal(failed.usage?.output, 2);
	const ok = await purchase(config, "17", grant, messages, dispatch, async () => packet("stop"));
	assert.equal(ok.state, "usable");
	assert.equal(ok.usage.cached, 3);
});
void test("paid calls are distinct across workspaces, trials and repeated positions", async () => {
	const root = { workspace: "17", run: "review", mode: "official" as const };
	const path = ["group", "1", "item", "decide", "1", "model", "0"];
	const key = await invocation(root, path);
	assert.equal(await invocation({ ...root }, [...path]), key);
	for (const other of [
		{ ...root, workspace: "18" },
		{ ...root, run: "new" },
		{ ...root, mode: "trial" as const },
	]) {
		assert.notEqual(await invocation(other, path), key);
	}
	assert.notEqual(await invocation(root, [...path, "2"]), key);
});
const refuseDispatch = async () => ({ ok: false, reason: "unbound" });
const forbidden = async () => assert.fail("purchase after refusal");
void test("an explicit dispatch refusal releases a new grant but cannot release a lost dispatch", async () => {
	const fresh = await purchase(config, "17", grant, messages, refuseDispatch, forbidden);
	const lost = await purchase(config, "17", grant, messages, refuseDispatch, forbidden, true);
	assert.equal(fresh.state, "refused");
	assert.equal(lost.state, "uncertain");
});
void test("mixed content, a wrong tool and multiple calls are refused with measured usage", async () => {
	const bindings = JSON.stringify({ "17/workspace:11": { ...endpoint, answerTool: true } });
	const call = { type: "function", function: { name: "respond", arguments: "{}" } };
	const wrong = { ...call, function: { ...call.function, name: "other" } };
	for (const message of [
		{ content: "extra", tool_calls: [call] },
		{ content: null, tool_calls: [wrong] },
		{ content: null, tool_calls: [call, call] },
	]) {
		const outcome = await purchase(
			bindings,
			"17",
			grant,
			messages,
			dispatch,
			async () =>
				Response.json({
					choices: [{ finish_reason: "tool_calls", message }],
					usage: { prompt_tokens: 32, completion_tokens: 12 },
				}),
			false,
			{ tools: [], tool_choice: { type: "function", function: { name: "respond" } } },
		);
		assert.equal(outcome.state, "refused");
		assert.equal(outcome.usage?.output, 12);
	}
});
