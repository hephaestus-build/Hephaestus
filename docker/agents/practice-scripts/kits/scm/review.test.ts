import assert from "node:assert/strict";
import { test } from "node:test";

import type { RecordReader } from "../../lib/core/record.ts";
import {
	readGeneralComments,
	readLinkedWorkItemCapture,
	readReviewComments,
	readReviewThreads,
	readPullRequestChecks,
} from "./review.ts";

/** One captured record; every other file is absent, as when a practice declares only this source. */
const evidence = (value: unknown, name?: string): RecordReader => ({
	record: async (asked) =>
		name === undefined || asked === name
			? { status: "FOUND", text: JSON.stringify(value) }
			: { status: "ABSENT" },
});

const readers = [
	{
		name: "linked_work_items.json",
		read: readLinkedWorkItemCapture,
		empty: { workItems: [], unresolvedReferences: [] },
		reviewCheck: {
			references: [],
			items: [],
			unresolved: [],
			otherRepositories: [],
			otherRepositoriesOmitted: 0,
		},
		invalid: [
			[],
			{},
			{ workItems: null },
			{ workItems: [null] },
			{ workItems: [{ number: "1", title: "Issue", body: "" }] },
			{ workItems: [{ number: 1, title: "Issue" }] },
			{ workItems: [{ number: 1, title: "Issue", body: "", subIssuesSource: "everything" }] },
			{ workItems: [], unresolvedReferences: ["1"] },
			...[{ field: "message" }, { end: 0 }, { start: 3 }, { number: -1 }, { local: 1 }].map(
				(invalid) => ({
					workItems: [{ number: 1, title: "Issue", body: "" }],
					references: [{ field: "body", start: 0, end: 2, local: true, number: 1, ...invalid }],
				}),
			),
			{ workItems: [], otherRepositories: [{ reference: "#1", closing: false }] },
			{
				workItems: [],
				otherRepositories: [{ reference: "a/b#1", closing: false, reason: "NO_ACCESS" }],
			},
			{
				workItems: [],
				otherRepositories: Array.from({ length: 21 }, () => ({
					reference: "a/b#1",
					closing: true,
				})),
			},
		],
	},
	{
		name: "comments.json",
		read: readReviewComments,
		empty: [],
		reviewCheck: [],
		invalid: [
			{},
			{ comments: [] },
			[null],
			[{ path: "src/a.ts" }],
			[{ path: "src/a.ts", body: 1 }],
			[{ body: "A comment with no path" }],
		],
	},
	{
		name: "general_comments.json",
		read: readGeneralComments,
		empty: { comments: [] },
		reviewCheck: [],
		invalid: [
			[],
			{},
			{ comments: null },
			{ comments: [null] },
			{ comments: [{}] },
			{ comments: [{ body: "Ask", bot: "false" }] },
		],
	},
	{
		name: "review_threads.json",
		read: readReviewThreads,
		empty: { threads: [], reviewDecisions: [] },
		reviewCheck: {
			threads: [],
			decisions: [],
			reviewDecision: undefined,
			decisionHistoryComplete: false,
		},
		invalid: [
			[],
			{},
			{ threads: [], reviewDecisions: {} },
			{ threads: [null], reviewDecisions: [] },
			{ threads: [{}], reviewDecisions: [] },
			{ threads: [{ state: "RESOLVED", line: "7" }], reviewDecisions: [] },
			{ threads: [], reviewDecisions: [{}] },
			{ threads: [], reviewDecisions: [{ state: "APPROVED", author: false }] },
		],
	},
];

void test("review decisions preserve the retained read time separately from provider submission time", async () => {
	const decision = {
		state: "CHANGES_REQUESTED",
		author: "reviewer",
		body: "Check the error path.",
		submittedAt: "2026-10-20T10:00:00Z",
		observedAt: "2026-10-21T11:00:00Z",
	};
	assert.deepEqual(
		await readReviewThreads(evidence({ threads: [], reviewDecisions: [decision] })),
		{
			threads: [],
			reviewDecision: undefined,
			decisionHistoryComplete: false,
			decisions: [{ ...decision, bot: false }],
		},
	);
});

void test("discussion readers preserve uncertain authorship on comments and decisions", async () => {
	const marked = {
		body: "A retained note",
		author: "service-account",
		quotesHephaestusMarker: true,
	};
	const inline = await readReviewComments(
		evidence([{ ...marked, path: "src/a.ts" }], "comments.json"),
	);
	const general = await readGeneralComments(
		evidence({ comments: [marked] }, "general_comments.json"),
	);
	const reviews = await readReviewThreads(
		evidence({ threads: [], reviewDecisions: [{ ...marked, state: "COMMENTED" }] }),
	);
	assert.equal(inline?.[0]?.quotesHephaestusMarker, true);
	assert.equal(general?.[0]?.quotesHephaestusMarker, true);
	assert.equal(reviews?.decisions[0]?.quotesHephaestusMarker, true);
});

for (const { name, read, empty, reviewCheck, invalid } of readers) {
	void test(`${name} distinguishes absent capture from measured empty data`, async () => {
		assert.equal(await read({ record: async () => ({ status: "ABSENT" }) }), null);
		assert.deepEqual(await read(evidence(empty, name)), reviewCheck);
	});
	void test(`${name} rejects wrong envelopes and malformed entries as unavailable`, async () => {
		for (const value of [null, true, "record", ...invalid]) {
			await assert.rejects(read(evidence(value, name)), (error: unknown) => {
				assert.ok(error instanceof Error);
				assert.deepEqual(error.cause, { reason: "NOT_CAPTURED", message: error.message });
				assert.ok(error.message.includes(name));
				return true;
			});
		}
	});
	void test(`${name} rejects malformed JSON as unavailable`, async () => {
		await assert.rejects(
			read({ record: async () => ({ status: "FOUND", text: "{" }) }),
			(error: unknown) => {
				assert.ok(error instanceof Error);
				assert.deepEqual(error.cause, { reason: "NOT_CAPTURED", message: error.message });
				assert.equal(error.message, `${name} is not valid JSON`);
				return true;
			},
		);
	});
}

void test("comment projection preserves captured body lines and omitted provider fields", async () => {
	const record = {
		record: async (name: string) =>
			name === "comments.json"
				? {
						status: "FOUND" as const,
						text: '[\n  {\n    "path": "src/a.ts",\n    "body": "Please fix this"\n  }\n]',
					}
				: { status: "ABSENT" as const },
	};
	assert.deepEqual(await readReviewComments(record), [
		{
			path: "src/a.ts",
			body: "Please fix this",
			recordLine: 4,
			outdated: false,
			bot: false,
			id: undefined,
			thread: undefined,
			inReplyTo: undefined,
			line: undefined,
			side: undefined,
			author: undefined,
			createdAt: undefined,
		},
	]);
});

void test("a left-out comment is read as one, with its line and without an author", async () => {
	const body = "A message that Hephaestus may not read.";
	const inline = await readReviewComments(
		evidence([{ body }, { path: "src/a.ts", body, author: "reviewer" }], "comments.json"),
	);
	assert.deepEqual(
		inline?.map(({ leftOut, author, path }) => ({ leftOut, author, path })),
		[
			{ leftOut: true, author: undefined, path: "" },
			{ leftOut: undefined, author: "reviewer", path: "src/a.ts" },
		],
	);
	const general = await readGeneralComments({
		record: async () => ({
			status: "FOUND",
			text: `{\n  "comments" : [ {\n    "body" : "${body}"\n  } ],\n  "truncated" : false\n}`,
		}),
	});
	assert.equal(general?.[0]?.leftOut, true);
	assert.equal(general[0].recordLine, 3);
});

void test("a linked issue is left out only when nothing of it but the marker is captured", async () => {
	const marker = "A message that Hephaestus may not read.";
	const capture = await readLinkedWorkItemCapture(
		evidence(
			{
				workItems: [
					{ number: 12, how: "closesOnMerge", title: marker, state: "OPEN", body: marker },
					{ number: 13, how: "mentions", title: marker, state: "OPEN", body: marker, url: null },
				],
			},
			"linked_work_items.json",
		),
	);
	assert.deepEqual(
		capture?.items.map(({ number, leftOut }) => ({ number, leftOut })),
		[
			{ number: 12, leftOut: true },
			{ number: 13, leftOut: undefined },
		],
	);
});

void test("the checks reader preserves unknown runs and does not turn an absent capture into an empty check", async () => {
	assert.equal(await readPullRequestChecks({ record: async () => ({ status: "ABSENT" }) }), null);
	const checks = {
		basis: { other_fields: "CAPTURE" },
		commit_sha: "a".repeat(40),
		head_checks: "PENDING",
	};
	assert.deepEqual(await readPullRequestChecks(evidence(checks)), checks);
	await assert.rejects(
		readPullRequestChecks(evidence({ ...checks, head_checks: "unknown" })),
		Error,
	);
});

void test("the discussion reader preserves the provider aggregate independently of submitted decisions", async () => {
	const read = await readReviewThreads(
		evidence({ threads: [], reviewDecisions: [], review_decision: "APPROVED" }),
	);
	assert.deepEqual(read, {
		threads: [],
		decisions: [],
		reviewDecision: "APPROVED",
		decisionHistoryComplete: false,
	});
});

void test("a record that the provider read did not finish cannot be read as absence", async () => {
	const unfinished = evidence({ threads: [], reviewDecisions: [], truncated: true });
	await assert.rejects(readReviewThreads(unfinished), (error) => error instanceof Error);
	await assert.rejects(
		readGeneralComments(evidence({ comments: [], truncated: true })),
		(error) => error instanceof Error,
	);

	await assert.doesNotReject(
		readReviewThreads(evidence({ threads: [], reviewDecisions: [], truncated: false })),
	);
});
