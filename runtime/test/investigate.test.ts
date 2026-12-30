import assert from "node:assert/strict";
import { test } from "node:test";
import type { Read } from "#src/contract/review.ts";
import { investigate } from "#src/investigate.ts";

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
void test("notes survive page eviction with original spans, even when a draft is rejected", async () => {
	const prompts: string[] = [];
	const responses = [
		{ op: "read", query },
		{ op: "note", statement: "Saw one.", quotes: [citation] },
		{ op: "drop", receipts: ["r"] },
		good,
	];
	const result = await investigate(
		options,
		[],
		async () => original,
		async (p) => {
			prompts.push(p);
			return JSON.stringify(responses.shift());
		},
	);
	assert.equal(result.observations[0]?.statement, "Saw one.");
	assert.match(prompts.at(-1) ?? "", /Saw one/u);
	assert.match(prompts.at(-1) ?? "", / {4}two/u);
	assert.deepEqual(result.value, good);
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
void test("a bad note keeps the read available for correction and only a bound note permits eviction", async () => {
	const prompts: string[] = [];
	const sequence = [
		{ op: "note", statement: "wrong", quotes: [{ ...citation, source: "wrong" }] },
		{ op: "note", statement: "fixed", quotes: [citation] },
		{ op: "drop", receipts: ["r"] },
		good,
	];
	const result = await investigate(
		options,
		[original],
		async () => original,
		async (p) => {
			prompts.push(p);
			return JSON.stringify(sequence.shift());
		},
	);
	assert.match(prompts[1] ?? "", /BAD_QUOTE/u);
	assert.match(prompts[1] ?? "", /a.ts/u);
	assert.doesNotMatch(prompts[3] ?? "", /a.ts/u);
	assert.equal(result.observations[0]?.statement, "fixed");
});
void test("an unbound drop cannot remove evidence and a wrong receipt does not evict another read", async () => {
	const prompts: string[] = [];
	const sequence = [{ op: "drop", receipts: ["wrong"] }, { op: "drop", receipts: ["r"] }, good];
	await investigate(
		options,
		[original],
		async () => original,
		async (p) => {
			prompts.push(p);
			return JSON.stringify(sequence.shift());
		},
	);
	for (const p of prompts.slice(1)) {
		assert.match(p, /a.ts/u);
		assert.match(p, /correction/u);
	}
});
void test("only the chosen host pages are visible to a model", async () => {
	const { selectPages } = await import("#src/investigate.ts");
	const full = { ...original, pages: [page, { ...page, id: "b", text: "different" }] };
	assert.deepEqual(selectPages([full], { receipt: "r", pages: ["a"] }), original);
	assert.throws(() => selectPages([full], { receipt: "other", pages: ["a"] }), /UNAVAILABLE/u);
	assert.throws(() => selectPages([full], { receipt: "r", pages: ["c"] }), /UNAVAILABLE/u);
});
