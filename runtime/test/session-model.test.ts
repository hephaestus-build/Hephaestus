import assert from "node:assert/strict";
import { test } from "node:test";
import { metered, readReceipt, waitForGrant } from "#src/mentoring/sessions/session-model.ts";
import { sha, type Env } from "#src/platform/runtime/transport.ts";

const part = 'data: {"choices":[{"finish_reason":"tool_calls"}]}\n\n';
const cost =
	'data: {"choices":[],"usage":{"prompt_tokens":12,"completion_tokens":8,"prompt_tokens_details":{"cached_tokens":3}}}\n\n';
const done = "data: [DONE]\n\n";
void test("Pi receives a tool call only with one complete usage receipt", () => {
	assert.deepEqual(readReceipt(part + cost + done), {
		usable: true,
		input: 12,
		output: 8,
		cached: 3,
	});
	for (const broken of [
		part + done,
		cost + done,
		part + cost,
		part + cost + cost + done,
		part + cost.replace(":3", ":13") + done,
	]) {
		assert.throws(() => readReceipt(broken));
	}
	assert.equal(readReceipt(part.replace("tool_calls", "length") + cost + done).usable, false);
});
void test("a session waits for capacity and honors cancellation before reserving again", async () => {
	const ask = { state: "waiting", retryAt: "2026-01-01T00:00:00Z" };
	const available = {
		state: "granted",
		lease: "1",
		expires: "2026-01-01T00:01:00Z",
		binding: { id: "a", digest: "b" },
		maxOutput: 8192,
	};
	const abort = new AbortController();
	let calls = 0;
	const request = async () => {
		calls += 1;
		return calls === 1 ? ask : available;
	};
	assert.deepEqual(
		await waitForGrant(request, abort.signal, async (ms) => assert.equal(ms, 100)),
		available,
	);
	assert.equal(calls, 2);
	calls = 0;
	await assert.rejects(
		waitForGrant(request, abort.signal, async () => {
			abort.abort();
		}),
	);
	assert.equal(calls, 1);
});

/** A session call for which Java fails the first `failures` requests of each operation. */
async function call(failures: number, dispatch = "send") {
	Object.assign(globalThis, { scheduler: { wait: async () => undefined } });
	const asked: Record<string, number> = {};
	const answers = new Map<string, object>([
		[
			"reserve",
			{
				state: "granted",
				lease: "1",
				expires: "2026-01-01T00:01:00Z",
				binding: { id: "instance:1", digest: await sha("a") },
				maxOutput: 8192,
			},
		],
		["dispatch", { state: dispatch }],
		["settle", { recorded: true }],
	]);
	// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- The call uses only these members
	const env = {
		MODELS: JSON.stringify({ "instance:1": { model: "a", url: "https://provider/v1" } }),
		TOKEN: "token",
		JAVA: {
			fetch: async (url: string) => {
				const op = url.slice(url.lastIndexOf("/") + 1);
				asked[op] = (asked[op] ?? 0) + 1;
				return op !== "settle" && asked[op] <= failures
					? new Response(null, { status: 500 })
					: Response.json({ ok: true, value: answers.get(op) });
			},
		},
		PROVIDER: {
			fetch: async () => {
				asked.provider = (asked.provider ?? 0) + 1;
				return new Response(part + cost + done);
			},
		},
	} as unknown as Env;
	const stored = new Map<string, unknown>();
	// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- The call uses only these members
	const storage = {
		get: async (key: string) => stored.get(key),
		put: async (key: string, value: unknown) => stored.set(key, value),
		delete: async (key: string) => stored.delete(key),
	} as unknown as DurableObjectStorage;
	const binding = {
		workspace: "1",
		principal: "account:2",
		generation: 1,
		audience: "PERSONAL",
		owner: "session:personal:1/2",
	};
	const send = metered(env, storage, binding, "call");
	const request = new Request("https://model.invalid", {
		method: "POST",
		body: JSON.stringify({ messages: [{}], stream: true }),
	});
	return { asked, answer: send(request) };
}
void test("a session asks Java again after a failure, and the model once", async () => {
	const { asked, answer } = await call(2);
	const { status } = await answer;
	assert.equal(status, 200);
	assert.deepEqual(asked, { reserve: 3, dispatch: 3, provider: 1, settle: 1 });
});
void test("a session gives up when Java stays away, and never asks the model without its permission", async () => {
	const away = await call(Infinity);
	await assert.rejects(away.answer);
	assert.deepEqual(away.asked, { reserve: 10 });
	// The answer to the first dispatch was lost, so the provider may have the request already.
	const lost = await call(1, "reconcile");
	await assert.rejects(lost.answer);
	assert.equal(lost.asked.provider, undefined);
});
