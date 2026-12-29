import assert from "node:assert/strict";
import { test } from "node:test";

import { after, before, fixture, merge } from "./bundled-workflow-fixture.ts";

const run = fixture("merges-only-after-approval");
const approved = { author: "sable", state: "APPROVED", submittedAt: before };
const request = { author: "reed", state: "CHANGES_REQUESTED", submittedAt: before };

const decide = async (reviewDecisions: unknown[], decisionHistoryComplete = false) =>
	run({
		records: { "review_threads.json": { threads: [], reviewDecisions, decisionHistoryComplete } },
	});

void test("a later approval is not evidence that approval stood at the merge", async () => {
	const { result } = await decide([{ ...approved, submittedAt: after }]);
	assert.equal(result.outcome, "COULD_NOT_DETERMINE");
});

void test("an undated dismissal can leave that approval unresolved without invalidating another person's approval", async () => {
	const dismissed = { ...approved, dismissed: true };
	const alone = await decide([dismissed]);
	const withAnother = await decide([dismissed, { ...approved, author: "reed" }]);
	assert.equal(alone.result.outcome, "COULD_NOT_DETERMINE");
	assert.equal(withAnother.result.outcome, "MET");
});

void test("a decision tied with the merge cannot settle the order", async () => {
	const { result } = await decide([{ ...approved, submittedAt: merge }], true);
	assert.equal(result.outcome, "COULD_NOT_DETERMINE");
});

void test("a bot or the author's own decision cannot approve or block", async () => {
	const noHuman = await decide([
		{ ...approved, author: "nori" },
		{ ...approved, bot: true },
	]);
	const onlyHumanApproval = await decide([approved, { ...request, bot: true }]);
	assert.equal(noHuman.result.outcome, "COULD_NOT_DETERMINE");
	assert.equal(onlyHumanApproval.result.outcome, "MET");
});

void test("an approval by someone else leaves a dated request standing and an undated request open", async () => {
	const known = await decide([approved, request]);
	assert.equal(known.result.outcome, "NOT_MET");
	assert.equal(known.result.problems[0]?.severity, "MAJOR");
	const unknown = await decide([approved, { ...request, submittedAt: undefined }]);
	assert.equal(unknown.result.outcome, "COULD_NOT_DETERMINE");
});

void test("a comment by the reviewer does not cancel a standing approval", async () => {
	const { result } = await decide([
		{ ...approved, submittedAt: "2026-03-01T09:00:00Z" },
		{ ...approved, state: "COMMENTED" },
	]);
	assert.equal(result.outcome, "MET");
});

void test("a dismissal that could have been a request stays ambiguous regardless of the change URL", async () => {
	const { result } = await run({
		metadata: { pr_url: "https://forge.example/team/app/-/merge_requests/7" },
		records: {
			"review_threads.json": {
				threads: [],
				reviewDecisions: [approved, { ...request, state: "DISMISSED" }],
			},
		},
	});
	assert.equal(result.outcome, "COULD_NOT_DETERMINE");
});

void test("a record that is not captured cannot be judged as an empty history", async () => {
	const missing = await run({});
	assert.equal(missing.result.outcome, "COULD_NOT_DETERMINE");
	const open = await run({ metadata: { is_merged: false, state: "OPEN" } });
	assert.equal(open.result.outcome, "DOES_NOT_APPLY");
});

void test("a decision without a known account can neither approve nor stand as a request", async () => {
	const unknownApproval = await decide([{ ...approved, author: undefined }], true);
	const unknownRequest = await decide([{ ...request, author: undefined }], true);
	const withKnown = await decide([approved, { ...request, author: undefined }]);
	assert.equal(unknownApproval.result.outcome, "COULD_NOT_DETERMINE");
	assert.equal(unknownRequest.result.outcome, "COULD_NOT_DETERMINE");
	assert.equal(withKnown.result.outcome, "COULD_NOT_DETERMINE");
});

void test("no recorded approval is a lapse only when the history covers the merge", async () => {
	const capturedHistory = await decide([{ ...approved, submittedAt: after }], true);
	assert.equal(capturedHistory.result.outcome, "NOT_MET");
	assert.equal(capturedHistory.result.problems[0]?.severity, "MINOR");
	const snapshot = await decide([{ ...approved, submittedAt: after }], false);
	assert.equal(snapshot.result.outcome, "COULD_NOT_DETERMINE");
});

void test("a captured account id excludes the author’s earlier login", async () => {
	const { result } = await run({
		metadata: { author_id: 17 },
		records: {
			"review_threads.json": {
				threads: [],
				reviewDecisions: [{ ...approved, authorId: 17, author: "old-nori" }],
				decisionHistoryComplete: true,
			},
		},
	});
	assert.equal(result.outcome, "NOT_MET");
});
