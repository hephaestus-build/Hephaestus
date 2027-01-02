import assert from "node:assert/strict";
import { test } from "node:test";
import { inspect } from "node:util";
import { purchase, permitted, invocation } from "#src/platform/runtime/models.ts";
import { investigate } from "#src/reviews/runs/investigate.ts";
import { permission, plantedKey } from "./provider.ts";

const model = { maxOutput: 4096, answerTool: false };
const withTool = { ...model, answerTool: true };
const messages = [{ role: "user", content: "input" }] as const;
const dispatch = async () => ({ ok: true, value: permission });
void test("a bound answer tool uses the review schema and corrects one invalid call in place", async () => {
	const sent: string[] = [];
	const valid = { kind: "unchecked", reason: "INCOMPLETE" };
	const result = await investigate(
		{ prompt: "Check.", format: "answer", schema: {}, tools: false },
		[],
		async () => assert.fail("unexpected read"),
		async (turns, index, tool) => {
			const outcome = await purchase(
				withTool,
				turns,
				dispatch,
				async (_url, init) => {
					assert.ok(typeof init.body === "string");
					sent.push(init.body);
					const args = JSON.stringify(index === 0 ? { kind: "check" } : valid);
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
			return { answer: outcome.answer };
		},
	);
	assert.deepEqual(result.value, valid);
	assert.equal(sent.length, 2);
	for (const request of sent) {
		assert.match(request, /"tool_choice":\{"type":"function","function":\{"name":"respond"\}\}/u);
		assert.match(request, /"maxLength":255/u);
		assert.doesNotMatch(request, /"maxLength":160/u);
		assert.match(request, /"max_tokens":4096/u);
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
void test("the permission of Java gives the address, the model and the header of the key", async () => {
	for (const [key, header, value] of [
		[{ header: "authorization", value: "secret" }, "authorization", "Bearer secret"],
		[{ header: "api-key", value: "secret" }, "api-key", "secret"],
		[undefined, "authorization", null],
	] as const) {
		const url = "https://models.example/v1/chat/completions";
		const given = { state: "send", url, model: "judge", ...(key && { key }) };
		const result = await purchase(
			model,
			messages,
			async () => ({ ok: true, value: given }),
			async (to, init) => {
				assert.equal(to, url);
				assert.equal(init.redirect, "manual");
				assert.equal(new Headers(init.headers).get(header), value);
				assert.ok(typeof init.body === "string");
				assert.match(init.body, /"model":"judge"/u);
				return packet("stop");
			},
		);
		assert.equal(result.state, "usable");
		assert.ok(!JSON.stringify(result).includes("secret"));
	}
});
const namesNoKey = (error: unknown) => !inspect(error).includes(plantedKey);
void test("a permission without a usable address sends nothing and names no key", async () => {
	for (const fault of [
		{ url: "ftp://provider/v1/chat/completions" },
		{ url: undefined },
		{ key: { header: "cookie", value: plantedKey } },
	]) {
		const answer = { ...permission, ...fault };
		assert.throws(() => permitted(answer), namesNoKey);
		const result = await purchase(
			model,
			messages,
			async () => ({ ok: true, value: answer }),
			async () => assert.fail("purchase after a malformed permission"),
		);
		assert.deepEqual(result, { state: "uncertain", reason: "UNCERTAIN" });
	}
});
void test("uncertain dispatch, reconcile and a cut response never produce a second request or a usable answer", async () => {
	let sends = 0;
	const cut = async () => {
		sends += 1;
		return new Response("{");
	};
	for (const answer of [
		async () => {
			throw new Error("Invalid response");
		},
		async () => ({ ok: true, value: { state: "reconcile" } }),
		dispatch,
	]) {
		const result = await purchase(model, messages, answer, cut);
		assert.equal(result.state, "uncertain");
	}
	assert.equal(sends, 1);
});
void test("a provider status without a usage receipt leaves the purchase uncertain", async () => {
	for (const status of [400, 401, 408, 500]) {
		const result = await purchase(
			model,
			messages,
			dispatch,
			async () => new Response(null, { status }),
		);
		assert.deepEqual(result, { state: "uncertain", reason: "UNCERTAIN" });
	}
});
void test("a provider over its rate reports the pause and no charge", async () => {
	for (const [status, delay, cooldownMs] of [
		[429, "17", 17_000],
		[503, "not a duration", 5000],
		[529, "0", 1],
		[429, "99999999999", 2_147_483_647],
	] as const) {
		const result = await purchase(
			model,
			messages,
			dispatch,
			async () => new Response(null, { status, headers: { "Retry-After": delay } }),
		);
		assert.deepEqual(result, { state: "throttled", cooldownMs });
	}
});
void test("a rate limit on the first request does not change the second request", async () => {
	const bodies: unknown[] = [];
	const results = [];
	for (const attempt of [1, 2]) {
		results.push(
			await purchase(model, messages, dispatch, async (_url, init) => {
				bodies.push(init.body);
				return attempt === 1
					? new Response(null, { status: 429, headers: { "retry-after": "3" } })
					: packet("stop");
			}),
		);
	}
	assert.deepEqual(results[0], { state: "throttled", cooldownMs: 3000 });
	assert.equal(results[1]?.state, "usable");
	assert.equal(bodies[0], bodies[1]);
});
void test("output that stops at the maximum is charged and returned as a partial answer", async () => {
	const stopped = await purchase(model, messages, dispatch, async () => packet("length"));
	assert.ok(stopped.state === "truncated");
	assert.equal(stopped.partial, "{}");
	assert.ok(!("answer" in stopped));
	assert.equal(stopped.usage.output, 2);
	const ok = await purchase(model, messages, dispatch, async () => packet("stop"));
	assert.ok(ok.state === "usable");
	assert.equal(ok.usage.cached, 3);
	const call = { type: "function", function: { name: "respond", arguments: '{"kind":' } };
	const cut = await purchase(
		withTool,
		messages,
		dispatch,
		async () =>
			Response.json({
				choices: [{ finish_reason: "length", message: { content: null, tool_calls: [call] } }],
				usage: { prompt_tokens: 5, completion_tokens: 2 },
			}),
		false,
		{ tools: [], tool_choice: { type: "function", function: { name: "respond" } } },
	);
	assert.deepEqual(
		[cut.state, "partial" in cut && cut.partial],
		["truncated", call.function.arguments],
	);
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
const refusePaused = async () => ({ ok: false, reason: "paused" });
const forbidden = async () => assert.fail("purchase after refusal");
void test("an explicit dispatch refusal releases a new grant but cannot release a lost dispatch", async () => {
	const fresh = await purchase(model, messages, refuseDispatch, forbidden);
	const lost = await purchase(model, messages, refuseDispatch, forbidden, true);
	assert.equal(fresh.state, "refused");
	assert.equal(lost.state, "uncertain");
});
void test("a call that an emergency stop refused was not sent and says so", async () => {
	assert.deepEqual(await purchase(model, messages, refusePaused, forbidden), {
		state: "refused",
		reason: "STOPPED",
	});
});
void test("mixed content, a wrong tool and multiple answers are refused with measured usage", async () => {
	const call = { type: "function", function: { name: "respond", arguments: "{}" } };
	const wrong = { ...call, function: { ...call.function, name: "other" } };
	for (const message of [
		{ content: "extra", tool_calls: [call] },
		{ content: null, tool_calls: [wrong] },
		{ content: null, tool_calls: [call, call] },
		{ content: null, tool_calls: [{ ...call, function: { name: "open", arguments: "{}" } }, call] },
	]) {
		const outcome = await purchase(
			withTool,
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
		assert.ok(outcome.state === "refused");
		assert.equal(outcome.usage?.output, 12);
	}
});
void test("a Review receives only the allowed reads, with no actions or operation override", async () => {
	const tool = {
		tools: [{ type: "function", function: { name: "open", description: "Open", parameters: {} } }],
		tool_choice: "required",
	};
	async function receive(name: string, args: object, ...others: string[]) {
		return purchase(
			withTool,
			messages,
			dispatch,
			async () =>
				Response.json({
					choices: [
						{
							finish_reason: "tool_calls",
							message: {
								content: null,
								tool_calls: [
									{ type: "function", function: { name, arguments: JSON.stringify(args) } },
									...others.map((other) => ({
										type: "function",
										function: { name: other, arguments: "{}" },
									})),
								],
							},
						},
					],
					usage: { prompt_tokens: 2, completion_tokens: 3 },
				}),
			false,
			tool,
		);
	}
	const input = { item: "work", partType: "text" };
	const read = await receive("open", input);
	assert.equal(read.state, "usable");
	assert.deepEqual(JSON.parse(read.answer), { op: "open", ...input });
	const several = await receive("open", input, "open");
	assert.equal(several.state, "usable");
	assert.deepEqual(JSON.parse(several.answer), { op: "open", ...input });
	const forged = await receive("open", { op: "search", ...input, text: "x" });
	assert.equal(forged.state, "usable");
	assert.deepEqual(JSON.parse(forged.answer), { op: "open" });
	for (const name of ["comment", "follow", "search"]) {
		const denied = await receive(name, input);
		assert.equal(denied.state, "refused");
	}
});
