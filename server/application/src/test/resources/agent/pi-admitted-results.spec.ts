import assert from "node:assert/strict";
import { once } from "node:events";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import {
	AdmissionUnreachableError,
	admittedResultSchema,
	isAdmissionServerError,
	admit,
	stagePractice,
	startPractice,
	parseAdmission,
} from "../../../main/resources/agent/pi-admitted-results.ts";

import { isJsonObject } from "../../../../../../docker/agents/practice-scripts/lib/core/json.ts";
import { z } from "../../../main/resources/agent/work/practice-scripts/lib/core/practice-script.ts";

await import("./short-waits.ts");

const admitted = {
	resultId: "123e4567-e89b-42d3-a456-426614174000",
	practiceSlug: "secure-authentication",
	outcome: "NOT_MET",
	evidence: { citations: [{ quote: "current state", path: "context/metadata.json" }] },
	problems: [
		{ id: "problem-1", severity: "MAJOR", citations: [{ quote: "insecure()", anchorable: true }] },
	],
	explanation: "An authentication call is unguarded.",
};

/** A call whose work never ends: a refused connection would wait for the gateway. */
const patience = new AbortController().signal;

void test("admission rejects an invalid identity, an unknown or missing outcome and a verdict inconsistent with its problems", () => {
	for (const result of [
		{ ...admitted, resultId: "result-1" },
		{ ...admitted, outcome: "WITHHELD" },
		{ ...admitted, outcome: null },
		{ ...admitted, outcome: "MET" },
		{ ...admitted, problems: [] },
		{ ...admitted, problems: [{ id: "", citations: [] }] },
		{ ...admitted, evidence: { citations: ["not a citation"] } },
	]) {
		assert.equal(admittedResultSchema.safeParse(result).success, false);
	}
	assert.equal(
		admittedResultSchema.safeParse({ ...admitted, outcome: "MET", problems: [] }).success,
		true,
	);
});

const response: unknown = JSON.parse(
	readFileSync(new URL("admission-response.json", import.meta.url), "utf8"),
);

assert.ok(isJsonObject(response));

void test("admission accepts the unchanged raw response", () => {
	assert.doesNotThrow(() => parseAdmission(response));
});

void test("a withheld practice is logged by its reason codes, never by the text of a result", (t) => {
	const canary = "sk-withheld-canary";
	const lines: string[] = [];
	t.mock.method(console, "error", (line: string) => {
		lines.push(line);
	});
	const [result] = z.array(z.looseObject({})).parse(response.admitted);

	parseAdmission({
		...response,
		admitted: [{ ...result, summary: canary, explanation: canary }],
		withheld: [
			{ practiceSlug: "names-things", itemId: "42", reason: "NO_EVIDENCE" },
			{ practiceSlug: "handles-errors", itemId: "42", reason: "duty_quote_unverified" },
			{ practiceSlug: "secure-authentication", itemId: "42", reason: "NO_EVIDENCE" },
		],
	});

	assert.deepEqual(lines, [
		"[pi-runner] admission.withheld withheld=3 reasons=NO_EVIDENCE,duty_quote_unverified",
	]);
	assert.ok(lines.every((line) => !line.includes(canary) && !line.includes("names-things")));
});

void test("admission refuses the version 3 answer", () => {
	assert.throws(() => parseAdmission({ ...response, contractVersion: 3 }));
});

void test("admission retries an interrupted answer with the exact frozen request", async () => {
	const request = { results: ["frozen measurement"] };
	const sent: string[] = [];
	const admission = await admit(
		request,
		async (body) => {
			sent.push(body);
			if (sent.length === 1) {
				request.results.push("must not enter the replay");
				return new Response("{", { status: 200 });
			}
			return Response.json(response);
		},
		patience,
	);
	assert.deepEqual(sent, [
		JSON.stringify({ results: ["frozen measurement"] }),
		JSON.stringify({ results: ["frozen measurement"] }),
	]);
	assert.equal(admission.results[0]?.practiceSlug, "handles-errors");
	assert.equal(admission.digest, "a".repeat(64));
});

void test("an explicit admission refusal is terminal", async () => {
	let calls = 0;
	await assert.rejects(
		admit(
			{},
			async () => {
				calls += 1;
				return Response.json({ detail: "not authorized" }, { status: 403 });
			},
			patience,
		),
		/admission was refused: HTTP 403/u,
	);
	assert.equal(calls, 1);
});

void test("a server error is reported once as the server's own, and a busy server after the work ended fails as unreachable", async () => {
	let calls = 0;
	await assert.rejects(
		admit(
			{},
			async () => {
				calls += 1;
				return Response.json(
					{ detail: "Only the bound invocation can record an execution failure." },
					{ status: 500 },
				);
			},
			patience,
		),
		(error) => isAdmissionServerError(error) && /HTTP 500/u.test(error.message),
	);
	assert.equal(calls, 1);
	calls = 0;
	await assert.rejects(
		admit(
			{},
			async () => {
				calls += 1;
				return new Response("", { status: 503 });
			},
			AbortSignal.abort(),
		),
		(error) => error instanceof AdmissionUnreachableError && /HTTP 503/u.test(error.message),
	);
	assert.equal(calls, 1, "after the work's end, the attempt ends at once");
});

void test("a 503 that has not cleared when the work ends fails as unreachable, so the attempt ends retryable", async () => {
	const work = new AbortController();
	let calls = 0;
	await assert.rejects(
		startPractice(
			"names",
			async () => {
				calls += 1;
				work.abort();
				return new Response("", { status: 503 });
			},
			work.signal,
		),
		(error) => error instanceof AdmissionUnreachableError && /HTTP 503/u.test(error.message),
	);
	assert.equal(calls, 1);
});

void test("a 503 whose body fails is still waited out, not ended as the runner's own failure", async () => {
	let calls = 0;
	assert.equal(
		await startPractice(
			"names",
			async () => {
				calls += 1;
				if (calls === 1) {
					const body = new ReadableStream({
						start(controller) {
							controller.error(new TypeError("terminated"));
						},
					});
					return new Response(body, { status: 503 });
				}
				return Response.json({ practiceSlug: "names", current: true });
			},
			patience,
		),
		true,
	);
	assert.equal(calls, 2);
});

void test("a server that answers 503 while its database is gone is asked again until it takes the call", async () => {
	let busy = 0;
	assert.equal(
		await startPractice(
			"names",
			async () => {
				// More 503s than the four attempts of an unreachable admission: only the wait outlasts them.
				if (busy < 5) {
					busy += 1;
					return Response.json({ title: "Database unavailable" }, { status: 503 });
				}
				return Response.json({ practiceSlug: "names", current: true });
			},
			patience,
		),
		true,
	);
	assert.equal(busy, 5);
});

for (const [field, value, path] of [
	["contractVersion", 3, ["contractVersion"]],
	["admissionDigest", "not a digest", ["admissionDigest"]],
	["withheld", [{ practiceSlug: "names-things" }], ["withheld", 0, "reason"]],
] as const) {
	void test(`admission rejects malformed ${field} at its issue path`, () => {
		assert.throws(
			() => parseAdmission({ ...response, [field]: value }),
			(failure: unknown) => {
				assert.ok(failure instanceof z.ZodError);
				assert.deepEqual(
					failure.issues.map((issue) => issue.path),
					[path],
				);
				return true;
			},
		);
	});
}

void test("staging repeats the same completed practice after its committed answer is lost", async () => {
	const request = { results: [{ practiceSlug: "names" }] };
	const sent: string[] = [];
	await stagePractice(
		"names",
		request,
		async (body) => {
			sent.push(body);
			if (sent.length === 1) {
				request.results.push({ practiceSlug: "later" });
				return new Response("{", { status: 200 });
			}
			return Response.json({ practiceSlug: "names", digest: "a".repeat(64) });
		},
		patience,
	);
	assert.deepEqual(sent, [sent[0], sent[0]]);
	assert.equal(sent[0], JSON.stringify({ results: [{ practiceSlug: "names" }] }));
});

void test("staging refuses another practice's acknowledgement and never retries an expired fence", async () => {
	await assert.rejects(
		stagePractice(
			"names",
			{},
			async () => Response.json({ practiceSlug: "other", digest: "a".repeat(64) }),
			patience,
		),
	);
	let calls = 0;
	await assert.rejects(
		stagePractice(
			"names",
			{},
			async () => {
				calls += 1;
				return new Response(null, { status: 409 });
			},
			patience,
		),
	);
	assert.equal(calls, 1);
});

void test("a replaced practice skips measurement only after the gateway identifies it", async () => {
	assert.equal(
		await startPractice(
			"names",
			async () => Response.json({ practiceSlug: "names", current: false }),
			patience,
		),
		false,
	);
	assert.equal(
		await startPractice(
			"names",
			async () => Response.json({ practiceSlug: "names", current: true }),
			patience,
		),
		true,
	);
	await assert.rejects(
		startPractice(
			"names",
			async () => Response.json({ practiceSlug: "other", current: false }),
			patience,
		),
	);
	await assert.rejects(
		startPractice(
			"names",
			async () => Response.json({ practiceSlug: "names", current: "false" }),
			patience,
		),
	);
});

void test("a refused connection waits for the gateway and sends the recorded request once it takes it", async () => {
	let refusals = 0;
	assert.equal(
		await startPractice(
			"names",
			async () => {
				// More refusals than the four attempts of an unreachable admission: only the wait outlasts them.
				if (refusals < 5) {
					refusals += 1;
					throw new TypeError("fetch failed", { cause: { code: "ECONNREFUSED" } });
				}
				return Response.json({ practiceSlug: "names", current: true });
			},
			patience,
		),
		true,
	);
	assert.equal(refusals, 5);
});

void test("a refused connection after its work ended fails as unreachable, so the attempt ends retryable", async () => {
	const ended = AbortSignal.abort();
	let calls = 0;
	await assert.rejects(
		startPractice(
			"names",
			async () => {
				calls += 1;
				throw new TypeError("fetch failed", { cause: { code: "ECONNREFUSED" } });
			},
			ended,
		),
		(error) => error instanceof AdmissionUnreachableError,
	);
	assert.equal(calls, 1, "after the work's end, the attempt ends at once");
});

void test("an admission that the gateway took but did not answer before the work ended fails as unreachable at once", async () => {
	let calls = 0;
	const ended = AbortSignal.timeout(300);
	const started = Date.now();
	await assert.rejects(
		admit(
			{},
			async (_body, signal) => {
				calls += 1;
				// The gateway took the request and is still working on it, as fetch waits for its answer.
				await once(signal, "abort");
				throw new Error("the call was aborted", { cause: signal.reason });
			},
			ended,
		),
		(error) => error instanceof AdmissionUnreachableError,
	);
	assert.ok(Date.now() - started < 2000, "the call ended with the work, not at its own timeout");
	assert.equal(calls, 1);
});
