import assert from "node:assert/strict";
import { once } from "node:events";
import { test } from "node:test";
import { startDigest } from "#src/start.ts";
import { Host, within, type Env } from "#src/transport.ts";

void test("a check waits for its run as long as an engine needs to stop", async (t) => {
	// The chart gives the engine 320 seconds to stop, and the check asks once a second.
	let left = 400;
	Object.assign(globalThis, { scheduler: { wait: async () => undefined } });
	t.after(() => Reflect.deleteProperty(globalThis, "scheduler"));
	const stopped = async () => {
		left -= 1;
		if (left > 0) {
			throw new Error("The engine stops");
		}
		return false;
	};
	const host = new Host(
		// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- The check reaches only the run object.
		{ RUN: { getByName: () => ({ stopped }) } } as unknown as Env,
		// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- The check runs no step.
		{} as never,
		{
			workspace: "1",
			principal: "system",
			generation: 1,
			audience: "OPERATIONAL",
			run: "run",
		},
		"instance",
		"official",
	);
	await host.active();
	assert.equal(left, 0);
});

void test("work ends at its time limit", async () => {
	await assert.rejects(
		within(1, async (signal) => {
			await once(signal, "abort");
			signal.throwIfAborted();
		}),
		{ name: "AbortError" },
	);
});

void test("Review start uses RuntimeProtocol field framing, including UTF-8 lengths", async () => {
	const digest = "ea433d48a4821be800dcbf35156dbf73b6c98d35fe33192520f0078e32931b57";
	assert.equal(await startDigest({ ä: "回答", a: [true, null, 1] }), digest);
	assert.equal(await startDigest({ a: [true, null, 1], ä: "回答" }), digest);
	assert.notEqual(await startDigest({ ä: "回答", a: [1, null, true] }), digest);
});
