import assert from "node:assert/strict";
import { test } from "node:test";
import { z } from "zod";

import {
	after,
	before,
	fixture,
	merge,
	numbered,
	outcomes,
	verdicts,
} from "./bundled-workflow-fixture.ts";

const run = fixture("merged-past-unresolved-review-threads");
const records = {
	"review_threads.json": {
		reviewDecisions: [],
		threads: [
			{ id: 2, state: "RESOLVED", createdAt: before, resolvedAt: after },
			{ id: 3, state: "UNRESOLVED", createdAt: after },
		],
	},
	"comments.json": [],
	"general_comments.json": { comments: [] },
};

void test("a resolution one minute after merge leaves the old thread open at merge", async () => {
	for (const answer of outcomes.slice(0, 3)) {
		const { reviewCheck } = await run({
			records,
			reply(options) {
				const expected = z.object({ status: z.string() });
				const items = numbered(options);
				assert.deepEqual(
					items.map(({ item }) => expected.parse(item).status),
					["open"],
				);
				return {
					verdicts: items.map(({ number }) => ({
						number,
						verdict: number === 1 ? answer : outcomes[3],
					})),
				};
			},
		});
		assert.equal(reviewCheck.outcome, answer.outcome);
	}
});

void test("a current resolution without a date does not establish a closed gate at merge", async () => {
	const { reviewCheck } = await run({
		records: {
			...records,
			"review_threads.json": {
				reviewDecisions: [],
				threads: [{ id: 2, state: "RESOLVED", createdAt: before }],
			},
		},
		reply(options) {
			const shape = z.object({ status: z.string() });
			const items = numbered(options);
			assert.deepEqual(
				items.map(({ item }) => shape.parse(item).status),
				["unknown"],
			);
			return {
				verdicts: [
					{
						number: 1,
						verdict: { outcome: "COULD_NOT_DETERMINE", reason: "The resolution has no date." },
					},
				],
			};
		},
	});
	assert.equal(reviewCheck.outcome, "COULD_NOT_DETERMINE");
});

void test("an open change has no merge-time gate", async () => {
	const { reviewCheck, calls } = await run({ metadata: { is_merged: false, state: "OPEN" } });
	assert.equal(reviewCheck.outcome, "DOES_NOT_APPLY");
	assert.equal(calls.length, 0);
});

void test("only gates proved to follow the merge need no judgment", async () => {
	const { reviewCheck, calls } = await run({
		records: {
			"review_threads.json": {
				threads: [{ id: 2, state: "UNRESOLVED", createdAt: after }],
				reviewDecisions: [{ state: "CHANGES_REQUESTED", submittedAt: after }],
			},
			"comments.json": [{ thread: 2, path: "a", body: "Wait", createdAt: after }],
			"general_comments.json": { comments: [] },
		},
	});
	assert.equal(calls.length, 0);
	assert.equal(reviewCheck.outcome, "MET");
	assert.deepEqual(
		reviewCheck.evidence?.map(({ quote }) => quote),
		[merge, "UNRESOLVED", "CHANGES_REQUESTED"].map((value) => JSON.stringify(value)),
	);
});

void test("ties, missing dates and conflicting records reach the judge with the waiver once", async () => {
	const request = { state: "CHANGES_REQUESTED", author: "Kai" };
	const { reviewCheck } = await run({
		records: {
			"review_threads.json": {
				threads: [
					{ id: 1, state: "RESOLVED", createdAt: after, resolvedAt: before },
					{ id: 2, state: "UNRESOLVED", createdAt: after },
					{ id: 3, state: "UNRESOLVED", createdAt: merge },
					{ id: 4, state: "UNRESOLVED" },
				],
				reviewDecisions: [
					{ ...request, submittedAt: after },
					{ ...request, submittedAt: merge },
					{ ...request, submittedAt: after, observedAt: before },
					{ ...request, submittedAt: "invalid" },
					request,
				],
			},
			"comments.json": [
				{ thread: 2, path: "a", body: "Hold this merge", author: "Kai", createdAt: before },
			],
			"general_comments.json": {
				comments: [
					{ body: "I withdraw the hold", author: "Kai", createdAt: merge },
					{ body: "Thanks", author: "nori", createdAt: after },
				],
			},
		},
		reply(options) {
			const gates = numbered(options).map(({ item }) => item);
			assert.deepEqual(
				gates.slice(0, 4).map((item) => z.object({ id: z.int(), status: z.string() }).parse(item)),
				[1, 2, 3, 4].map((id) => ({ id, status: "unknown" })),
			);
			assert.deepEqual(gates.slice(4), [
				...[1, 2, 3, 4].map((index) => ({ kind: "decision", index })),
				{ kind: "comment", index: 0 },
				{ kind: "comment", index: 1 },
			]);
			const payload = JSON.stringify(options.data);
			for (const text of ["Hold this merge", "I withdraw the hold", "Thanks"]) {
				assert.equal(payload.split(text).length, 2);
			}
			assert.match(payload, /general_comments\.json/u);
			assert.doesNotMatch(JSON.stringify(gates), /Hold this merge|I withdraw the hold/u);
			return verdicts(options, outcomes[2]);
		},
	});
	assert.equal(reviewCheck.outcome, "COULD_NOT_DETERMINE");
});

void test("a missing or truncated discussion cannot prove a clear merge", async () => {
	for (const comments of [undefined, { comments: [], truncated: true }]) {
		const { reviewChecks } = await run({
			records: {
				"review_threads.json": { threads: [], reviewDecisions: [] },
				"comments.json": [],
				...(comments ? { "general_comments.json": comments } : {}),
			},
		});
		assert.deepEqual(reviewChecks, []);
	}
});

void test("impossible event order stays uncertain even when all dates follow the merge", async () => {
	const later = "2026-03-01T10:05:00Z";
	const { reviewCheck } = await run({
		records: {
			"review_threads.json": {
				threads: [
					{ id: 1, state: "RESOLVED", createdAt: later, resolvedAt: after },
					{ id: 2, state: "UNRESOLVED", createdAt: later },
				],
				reviewDecisions: [{ state: "CHANGES_REQUESTED", submittedAt: later, observedAt: after }],
			},
			"comments.json": [{ thread: 2, path: "a", body: "Wait", createdAt: after }],
			"general_comments.json": { comments: [] },
		},
		reply(options) {
			const gates = numbered(options).map(({ item }) => item);
			assert.deepEqual(
				gates.map((item) =>
					z.object({ kind: z.string(), status: z.string().optional() }).parse(item),
				),
				[
					{ kind: "thread", status: "unknown" },
					{ kind: "thread", status: "unknown" },
					{ kind: "decision" },
				],
			);
			return verdicts(options, outcomes[2]);
		},
	});
	assert.equal(reviewCheck.outcome, "COULD_NOT_DETERMINE");
});
