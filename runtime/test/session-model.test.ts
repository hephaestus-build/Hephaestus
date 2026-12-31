import assert from "node:assert/strict";
import { test } from "node:test";
import { readReceipt, waitForGrant } from "#src/session-model.ts";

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
