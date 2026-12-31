import assert from "node:assert/strict";
import { test } from "node:test";
import { z } from "zod";
import { Host, type Env } from "#src/transport.ts";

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

void test("a call that an emergency stop refuses waits and gives the practice no other end", async () => {
	const answers = ["paused", "paused", undefined];
	let slept = 0;
	const step = {
		do: async (_name: string, _policy: object, work: () => Promise<unknown>) => work(),
		sleep: async () => {
			slept += 1;
		},
	};
	const fetch = async () => {
		const reason = answers.shift();
		return Response.json(
			reason === undefined ? { ok: true, value: "lease" } : { ok: false, reason },
		);
	};
	const host = new Host(
		// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- The call reaches only Java.
		{ RUN: { getByName: () => ({}) }, JAVA: { fetch }, TOKEN: "token" } as unknown as Env,
		// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- The call runs and sleeps only.
		step as never,
		{ workspace: "1", principal: "system", generation: 1, audience: "OPERATIONAL", run: "run" },
		"instance",
		"official",
	);
	// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- Java reads the body, and it is not here.
	assert.equal(await host.java("reserve", "call", {} as never, z.string()), "lease");
	assert.equal(slept, 2);
});
