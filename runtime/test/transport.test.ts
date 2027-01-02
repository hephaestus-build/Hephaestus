import assert from "node:assert/strict";
import { once } from "node:events";
import { test } from "node:test";
import { z } from "zod";
import { startDigest } from "#src/platform/runtime/start.ts";
import { Host, javaRequest, within, type Env } from "#src/platform/runtime/transport.ts";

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

void test("a busy access check retries the same session request within a bound", async (t) => {
	const waits: number[] = [];
	Object.assign(globalThis, {
		scheduler: {
			wait: async (ms: number) => {
				waits.push(ms);
			},
		},
	});
	t.after(() => Reflect.deleteProperty(globalThis, "scheduler"));
	const requests: string[] = [];
	let status = 503;
	const fetch = async (_url: string, request: RequestInit) => {
		assert.ok(typeof request.body === "string");
		requests.push(request.body);
		if (requests.length === 3) {
			return Response.json({ ok: true, value: { recorded: true } });
		}
		return new Response(null, { status });
	};
	// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- Only the Java binding receives this request.
	const env = { JAVA: { fetch } } as unknown as Env;
	const binding = {
		workspace: "17",
		owner: "session:shared:1",
		principal: "system",
		generation: 1,
		audience: "OPERATIONAL",
	};
	const send = async () => javaRequest(env, binding, "ended", "one", { end: "decided" });
	assert.deepEqual(await send(), { ok: true, value: { recorded: true } });
	assert.equal(new Set(requests).size, 1);
	assert.equal(waits.length, 2);
	await assert.rejects(send, /unavailable/u);
	assert.equal(requests.length, 8);
	status = 403;
	assert.deepEqual(await send(), { ok: false, reason: "denied" });
	assert.equal(requests.length, 9);
});

void test("a run waits while the tool reads again who can open the work", async () => {
	const sleeps: number[] = [];
	const names: string[] = [];
	let later = 3;
	const env = {
		RUN: { getByName: () => ({ stopped: async () => false }) },
		JAVA: {
			fetch: async () => {
				later -= 1;
				return Response.json(
					later < 0 ? { ok: true, value: { kept: true } } : { ok: false, reason: "later" },
				);
			},
		},
	};
	const step = {
		do: async (name: string, _policy: object, run: () => Promise<string>) => {
			names.push(name);
			return run();
		},
		sleep: async (_name: string, ms: number) => {
			sleeps.push(ms);
		},
	};
	const host = new Host(
		// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- The call reaches only Java and the run object.
		env as unknown as Env,
		// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- The call only runs steps and sleeps.
		step as never,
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
	const ask = async () =>
		host.java(
			"imageTokens",
			"one",
			{ owner: { kind: "run", id: "run" } },
			z.strictObject({ kept: z.literal(true) }),
		);
	assert.deepEqual(await ask(), { kept: true });
	assert.deepEqual(sleeps, [1000, 2000, 4000]);
	assert.equal(new Set(names).size, 4, "the engine replays a step by its name");
	later = Number.POSITIVE_INFINITY;
	await assert.rejects(ask, { reason: "UNAVAILABLE" });
});
