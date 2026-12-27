import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import test from "node:test";

import { GatewayUnavailableError } from "../../../main/resources/agent/gateway-connection.ts";
import { ATTEMPT_ENDED } from "../../../main/resources/agent/pi-model-failure.ts";
import {
	reviewSteps,
	StepError,
	STEP_LIMITS,
	type Json,
	type StepAt,
} from "../../../main/resources/agent/review-steps.ts";
import { z } from "../../../main/resources/agent/work/practice-scripts/lib/core/practice-script.ts";

const STEP = "3f0c1e1a-6a35-4bb0-9b0e-0d6b6b8d1c11";
const PACKAGE = "a".repeat(64);

type Answer = () => Response | Promise<Response>;

const run: Answer = () => Response.json({ stepId: STEP, done: false, tryNumber: 1 });
const stored =
	(output: unknown): Answer =>
	() =>
		Response.json({ stepId: STEP, done: true, output });
const ended: Answer = () => new Response(null, { status: 204 });
const lost: Answer = () => {
	throw new TypeError("fetch failed", { cause: { code: "ECONNRESET" } });
};
const refused =
	(status: number, detail: string): Answer =>
	() =>
		Response.json({ detail }, { status });

/** A gateway that gives the answers in their order and keeps what was sent. */
function gateway(answers: Answer[], signal = new AbortController().signal) {
	const sent: { route: string; body: Record<string, unknown> }[] = [];
	const steps = reviewSteps({
		url: "http://server/steps",
		headers: { authorization: "Bearer sandbox-token" },
		signal,
		redact: (body) => body.replaceAll("sandbox-token", "***"),
		transport: async (input, init) => {
			assert.ok(typeof input === "string" && typeof init?.body === "string");
			sent.push({
				route: input.replace("http://server/steps/", ""),
				body: z.record(z.string(), z.unknown()).parse(JSON.parse(init.body)),
			});
			const answer = answers.shift();
			assert.ok(answer, "a call that the test does not expect");
			return answer();
		},
	});
	return { steps, sent };
}

function at(change: Partial<StepAt> = {}): StepAt {
	return { name: "read", kind: "READ", input: null, workflowDigest: PACKAGE, ...change };
}

void test("a step runs once, stores its output, and gives it back without running", async () => {
	const first = gateway([run, ended]);
	const done = await first.steps.step(at(), async () => ({ files: ["a.ts"] }));

	assert.deepEqual(done, { path: "read", output: { files: ["a.ts"] } });
	assert.deepEqual(
		first.sent.map((call) => call.route),
		["begin", `${STEP}/finish`],
	);
	assert.deepEqual(first.sent[1]?.body, { status: "SUCCEEDED", output: { files: ["a.ts"] } });

	const again = gateway([stored({ files: ["a.ts"] })]);
	const replayed = await again.steps.step(at(), async (): Promise<{ files: string[] }> => {
		throw new Error("a finished step does not run again");
	});
	assert.deepEqual(replayed, done);
});

void test("the first run and a later attempt see the same text of an output", async () => {
	const first = gateway([run, ended]);
	const done = await first.steps.step(at(), async (): Promise<Json> => ({
		b: "sandbox-token",
		a: [-0, { d: 1, c: 2 }],
	}));
	const again = gateway([stored({ a: [0, { c: 2, d: 1 }], b: "***" })]);
	const replayed = await again.steps.step(at(), async (): Promise<Json> => null);

	assert.equal(JSON.stringify(done.output), '{"a":[0,{"c":2,"d":1}],"b":"***"}');
	assert.equal(JSON.stringify(replayed.output), JSON.stringify(done.output));
});

void test("a path tells rounds, votes and parents apart and holds no word of the work", async () => {
	const { steps, sent } = gateway([run, run, ended, run, ended, ended]);
	const { output } = await steps.step(
		at({ name: "check-files", kind: "WORKFLOW" }),
		async (_signal, parent) => {
			const round = await steps.step(at({ parent, key: "src/Ana Lee.ts" }), async () => null);
			const vote = await steps.step(
				at({ parent: round.path, name: "judge", vote: 2, dependsOn: [round.path, round.path] }),
				async () => null,
			);
			return [round.path, vote.path];
		},
	);

	const digest = createHash("sha256").update("src/Ana Lee.ts").digest("hex").slice(0, 32);
	const round = `check-files/read[${digest}]`;
	assert.deepEqual(output, [round, `${round}/judge~2`]);
	assert.equal(sent[1]?.body.loopKey, "src/Ana Lee.ts");
	assert.deepEqual(sent[3]?.body.dependsOn, [round]);
});

void test("the order of keys in an input changes no digest, and a value does", async () => {
	const { steps, sent } = gateway([run, ended, run, ended, run, ended]);
	await steps.step(at({ key: "1", input: { a: 1, b: { c: 2, d: 3 } } }), async () => null);
	await steps.step(at({ key: "2", input: { b: { d: 3, c: 2 }, a: 1 } }), async () => null);
	await steps.step(at({ key: "3", input: { a: 1, b: { c: 2, d: 4 } } }), async () => null);

	assert.equal(sent[0]?.body.inputDigest, sent[2]?.body.inputDigest);
	assert.notEqual(sent[0]?.body.inputDigest, sent[4]?.body.inputDigest);
});

void test("a name that could hold work, and a place used twice, are refused before a call", async () => {
	const { steps, sent } = gateway([run, ended]);
	for (const name of ["Read", "read ana", "read_file", "-read", "", "a".repeat(65)]) {
		await assert.rejects(
			steps.step(at({ name }), async () => null),
			StepError,
		);
	}
	await steps.step(at(), async () => null);
	await assert.rejects(
		steps.step(at(), async () => null),
		(error) => error instanceof StepError && error.stops && error.code === "STEP_REPEATED",
	);
	assert.equal(sent.length, 2);
});

void test("a failed step names its reason and keeps the error of the work", async () => {
	const failure = new StepError("READ_DENIED", "no access, sandbox-token");
	const { steps, sent } = gateway([run, ended, run, ended, run, ended, run, ended, run, ended]);

	await assert.rejects(
		steps.step(at({ key: "1" }), async () => {
			throw failure;
		}),
		(error) => error === failure,
	);
	assert.deepEqual(sent[1]?.body, {
		status: "FAILED",
		reason: "READ_DENIED",
		error: "no access, ***",
	});
	await assert.rejects(
		steps.step(at({ key: "2" }), async () => {
			throw new TypeError("x".repeat(600));
		}),
		TypeError,
	);
	assert.equal(sent[3]?.body.reason, "PROGRAM_FAILED");
	assert.equal(String(sent[3].body.error).length, 500);
	await assert.rejects(
		steps.step(at({ key: "5" }), async () => {
			throw new Error(`${"x".repeat(495)}sandbox-token`);
		}),
		Error,
	);
	assert.equal(sent[5]?.body.error, `${"x".repeat(495)}***`);
	await assert.rejects(
		steps.step(at({ key: "3" }), async () => "x".repeat(STEP_LIMITS.outputBytes)),
		(error) => error instanceof StepError && !error.stops && error.code === "LIMIT",
	);
	assert.equal(sent[7]?.body.reason, "LIMIT");
	let deep: Json = null;
	for (let level = 0; level < 5000; level += 1) {
		deep = [deep];
	}
	await assert.rejects(
		steps.step(at({ key: "4" }), async () => deep),
		(error) => error instanceof StepError && error.code === "INVALID_OUTPUT",
	);
	assert.equal(sent[9]?.body.reason, "INVALID_OUTPUT");
});

void test("an output that the server cannot store ends the step as failed", async () => {
	const { steps, sent } = gateway([run, refused(422, "INVALID_OUTPUT"), ended]);
	await assert.rejects(
		steps.step(at(), async () => "\u0000"),
		(error) => error instanceof StepError && !error.stops && error.code === "INVALID_OUTPUT",
	);
	assert.equal(sent[2]?.body.reason, "INVALID_OUTPUT");
});

void test("a refusal stops the program with the server's code, and its work never runs", async () => {
	for (const [detail, code] of [
		[ATTEMPT_ENDED, "ATTEMPT_ENDED"],
		["STEP_CHANGED", "STEP_CHANGED"],
		["STEP_EXPIRED", "STEP_EXPIRED"],
	] as const) {
		const { steps } = gateway([refused(409, detail)]);
		await assert.rejects(
			steps.step(at(), async () => assert.fail("the work ran")),
			(error) => error instanceof StepError && error.stops && error.code === code,
		);
	}
	const unknown = gateway([refused(400, "src/Ana Lee.ts is wrong")]);
	await assert.rejects(
		unknown.steps.step(at(), async () => null),
		(error) =>
			error instanceof StepError && error.code === "STEP_REFUSED" && !error.message.includes("Ana"),
	);
});

void test("a busy server and a lost answer are asked again with the same call", async () => {
	const { steps, sent } = gateway([() => new Response("busy", { status: 503 }), lost, run, ended]);

	await steps.step(at(), async () => null);

	assert.deepEqual(sent[0], sent[1]);
	assert.deepEqual(sent[1], sent[2]);
	const gone = gateway([lost, lost, lost]);
	await assert.rejects(
		gone.steps.step(at(), async () => null),
		GatewayUnavailableError,
	);
});

void test("an error of the server is asked again a few times and then stops the program", async () => {
	const failed: Answer = () => new Response("failed", { status: 500 });
	const { steps, sent } = gateway([failed, failed, run, failed, failed, ended]);

	await steps.step(at(), async () => null);

	assert.deepEqual(sent[0], sent[2]);
	assert.deepEqual(sent[3], sent[5]);
	const broken = gateway([failed, failed, failed]);
	await assert.rejects(
		broken.steps.step(at(), async () => null),
		(error) => error instanceof StepError && error.stops && error.code === "STEP_REFUSED",
	);
});

void test("a step that the end of the work cut off stays open for the next attempt", async () => {
	const work = new AbortController();
	const { steps, sent } = gateway([run], work.signal);
	await assert.rejects(
		steps.step(at(), async (signal) => {
			work.abort(new Error("the lease ended"));
			signal.throwIfAborted();
			return null;
		}),
		/the lease ended/u,
	);
	assert.deepEqual(
		sent.map((call) => call.route),
		["begin"],
	);

	const away = gateway([run, lost, lost, lost]);
	await assert.rejects(
		away.steps.step(at({ kind: "WORKFLOW" }), async (_signal, parent) => {
			await away.steps.step(at({ parent }), async () => null);
			return null;
		}),
		GatewayUnavailableError,
	);
	assert.ok(away.sent.every((call) => call.route === "begin"));
});
