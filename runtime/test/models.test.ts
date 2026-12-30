import assert from "node:assert/strict";
import { test } from "node:test";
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
	for (const status of [400, 401, 408, 429, 503]) {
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
