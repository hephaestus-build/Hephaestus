import assert from "node:assert/strict";
import { test } from "node:test";
import { WorkflowError } from "#src/channel.ts";
import type { Read } from "#src/contract/review.ts";
import { conversation, investigate } from "#src/investigate.ts";
import { answer } from "#src/schema.ts";

const pin = {
	work: "work",
	revision: "revision",
	asOf: "2026-01-01T00:00:00Z",
	manifest: { id: "m", digest: "m" },
};
const query = { op: "source", scope: "record" } as const;
const citation = { source: "s", revision: "r", from: 1, to: 2, quote: "one\n  two" };
const page = {
	...citation,
	text: "  one\n    two",
	plain: "",
	path: "a.ts",
	receipt: "r",
	id: "a",
};
const original: Read = {
	receipt: {
		id: "r",
		query,
		scope: "record",
		pin,
		status: "complete",
		omitted: [],
		matches: 1,
		total: 1,
		scanned: 1,
	},
	pages: [page],
};
const options = {
	prompt: "Check.",
	format: "answer" as const,
	schema: {},
	tools: { maxCalls: 4, maxInputTokens: 64_000 },
};
const good = {
	kind: "checked",
	reason: "Checked.",
	evidence: [{ kind: "observed", statement: "One.", quotes: [citation] }],
};
void test("reserve one answer after truncation without accepting partial text or starting over", async () => {
	const requests: string[] = [];
	const result = await investigate(
		options,
		[original],
		async () => assert.fail("unexpected read"),
		async (messages, index) => {
			requests.push(JSON.stringify(messages));
			if (index === 0) {
				throw new WorkflowError("ANSWER_TOO_LONG");
			}
			return JSON.stringify(good);
		},
	);
	assert.equal(requests.length, 2);
	assert.match(requests[1] ?? "", /a.ts/u);
	assert.match(requests[1] ?? "", /answer only/iu);
	assert.deepEqual(result.value, good);
});
void test("a second truncation ends the step and uncertain dispatch never gets an answer retry", async () => {
	for (const reason of ["ANSWER_TOO_LONG", "UNCERTAIN"] as const) {
		let calls = 0;
		await assert.rejects(
			investigate(
				options,
				[original],
				async () => original,
				async () => {
					calls += 1;
					throw new WorkflowError(reason);
				},
			),
			{ message: reason },
		);
		assert.equal(calls, reason === "ANSWER_TOO_LONG" ? 2 : 1);
	}
});
void test("citation repair stays in the same conversation with the read, bad answer and verified observations", async () => {
	const prompts: string[] = [];
	const bad = {
		...good,
		evidence: [
			...good.evidence,
			{ kind: "observed", statement: "wrong", quotes: [{ ...citation, source: "wrong" }] },
		],
	};
	const responses = [{ op: "read", query }, bad, good];
	const result = await investigate(
		options,
		[],
		async () => original,
		async (messages) => {
			prompts.push(JSON.stringify(messages));
			return JSON.stringify(responses.shift());
		},
	);
	const last = prompts.at(-1) ?? "";
	assert.match(last, /a.ts/u);
	assert.match(last, /assistant/u);
	assert.match(last, /wrong/u);
	assert.match(last, /BAD_QUOTE/u);
	assert.doesNotMatch(last, /Save observations|drop|note/u);
	assert.equal(result.observations[0]?.statement, "One.");
	assert.deepEqual(result.value, good);
});
void test("a workflow check reopens the same agent and cannot reset its call allowance", async () => {
	const state = conversation();
	const prompts: string[] = [];
	const run = async (correction?: string) =>
		investigate(
			{ ...options, tools: false, correction },
			[original],
			async () => original,
			async (messages) => {
				prompts.push(JSON.stringify(messages));
				return JSON.stringify(good);
			},
			undefined,
			state,
		);
	await run();
	await run("Please check the author.");
	assert.match(prompts.at(-1) ?? "", /Checked\./u);
	assert.match(prompts.at(-1) ?? "", /check the author/u);
	await assert.rejects(run("again"), /RESOURCE_LIMIT/u);
});
void test("a read outside the allowlist and an exhausted allowance cannot reach Work", async () => {
	let reads = 0;
	let calls = 0;
	const work = async () => {
		reads += 1;
		return original;
	};
	const ask = async () => {
		calls += 1;
		return JSON.stringify({ op: "read", query });
	};
	await assert.rejects(
		investigate({ ...options, tools: { ...options.tools, allow: ["search"] } }, [], work, ask),
		/UNSUPPORTED/u,
	);
	await assert.rejects(
		investigate({ ...options, tools: { ...options.tools, maxInputTokens: 1 } }, [], work, ask),
		/RESOURCE_LIMIT/u,
	);
	assert.equal(reads, 0);
	assert.equal(calls, 1);
});
void test("a malformed judgment gets a field-specific correction without copying the draft", async () => {
	const requests: string[] = [];
	const result = await investigate(
		options,
		[original],
		async () => assert.fail("unexpected read"),
		async (messages, index) => {
			requests.push(messages.at(-1)?.content ?? "");
			if (index === 0) {
				return JSON.stringify({
					kind: "result",
					judgment: { outcome: "MET", extra: "untrusted draft" },
				});
			}
			return JSON.stringify(good);
		},
	);
	assert.deepEqual(result.value, good);
	assert.equal(requests.length, 2);
	assert.match(requests[1] ?? "", /judgment\.summary/u);
	assert.doesNotMatch(requests[1] ?? "", /untrusted draft/u);
});
void test("judgment lengths are checked before submission and the correction names the limit", async () => {
	const summary = "a".repeat(160);
	const judgment = { outcome: "MET", summary, evidence: good.evidence };
	const valid = { kind: "result", judgment };
	const result = await investigate(
		options,
		[original],
		async () => assert.fail("unexpected read"),
		async (messages, index) => {
			if (index === 0) {
				return JSON.stringify({ ...valid, judgment: { ...judgment, summary: `${summary}x` } });
			}
			assert.match(messages.at(-1)?.content ?? "", /judgment\.summary.*160/u);
			return JSON.stringify(valid);
		},
	);
	assert.deepEqual(result.value, valid);
	const claim = { ...good.evidence[0], statement: "x".repeat(4000) };
	const accepted = (evidence: object[]) =>
		answer.safeParse({ ...valid, judgment: { ...judgment, evidence } }).success;
	assert.ok(accepted([claim, claim, { ...claim, statement: "x".repeat(1998) }]));
	assert.ok(!accepted([claim, claim, { ...claim, statement: "x".repeat(1999) }]));
	assert.ok(!accepted([{ ...claim, statement: `${claim.statement}x` }]));
	assert.ok(!accepted([{ ...claim, quotes: [{ ...citation, quote: "x".repeat(4097) }] }]));
	assert.ok(!accepted([{ ...claim, statement: "bad\0text" }]));
	assert.ok(
		!answer.safeParse({
			kind: "result",
			judgment: {
				outcome: "NOT_MET",
				summary,
				problems: [{ ...claim, statement: `${summary}x`, severity: "MAJOR" }],
			},
		}).success,
	);
});
void test("a quote from a different revision triggers one correction", async () => {
	let calls = 0;
	const result = await investigate(
		options,
		[original],
		async () => original,
		async () =>
			JSON.stringify(
				(calls += 1) === 1
					? {
							...good,
							evidence: [{ ...good.evidence[0], quotes: [{ ...citation, revision: "stale" }] }],
						}
					: good,
			),
	);
	assert.equal(calls, 2);
	assert.deepEqual(result.value, good);
});
void test("only the chosen host pages are visible to a model", async () => {
	const { selectPages } = await import("#src/investigate.ts");
	const full = { ...original, pages: [page, { ...page, id: "b", text: "different" }] };
	assert.deepEqual(selectPages([full], { receipt: "r", pages: ["a"] }), original);
	assert.throws(() => selectPages([full], { receipt: "other", pages: ["a"] }), /UNAVAILABLE/u);
	assert.throws(() => selectPages([full], { receipt: "r", pages: ["c"] }), /UNAVAILABLE/u);
});

void test("a diff presents exact citation coordinates both initially and after a read", async () => {
	const text = "355\t+\tif (changed) {\n356\t+\t  check();";
	const diff = {
		...original,
		pages: [{ ...page, from: 12, to: 13, text, plain: text }],
	};
	const requests: string[] = [];
	await investigate(
		options,
		[diff],
		async () => diff,
		async (messages, index) => {
			requests.push(messages.at(-1)?.content ?? "");
			if (index === 0) {
				return JSON.stringify({ op: "read", query });
			}
			return JSON.stringify({
				...good,
				evidence: [
					{
						kind: "observed",
						statement: "Checked.",
						quotes: [{ ...citation, from: 12, to: 13, quote: text }],
					},
				],
			});
		},
	);
	assert.equal(requests.length, 2);
	for (const request of requests) {
		assert.ok(
			request.includes(
				JSON.stringify([
					[12, "355\t+\tif (changed) {"],
					[13, "356\t+\t  check();"],
				]),
			),
		);
	}
});
void test("schema, length and workflow corrections share one allowance", async () => {
	for (const first of ["schema", "length", "workflow"]) {
		const state = conversation();
		const run = async (correction?: string) =>
			investigate(
				{ ...options, correction },
				[original],
				async () => assert.fail("unexpected read"),
				async (_messages, index) => {
					if (first === "schema" && index === 0) {
						return "{}";
					}
					if ((first === "length" && index === 0) || (first === "workflow" && index === 1)) {
						throw new WorkflowError("ANSWER_TOO_LONG");
					}
					return JSON.stringify(good);
				},
				undefined,
				state,
			);
		await run();
		await assert.rejects(run("Check again."), {
			message: first === "workflow" ? "ANSWER_TOO_LONG" : "INVALID_ANSWER",
		});
		assert.equal(state.calls, 2);
	}
});
