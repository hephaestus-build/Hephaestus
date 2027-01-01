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
	const { reviewCheck } = await decide([{ ...approved, submittedAt: after }]);
	assert.equal(reviewCheck.outcome, "COULD_NOT_DETERMINE");
});

void test("an undated dismissal can leave that approval unresolved without invalidating another person's approval", async () => {
	const dismissed = { ...approved, dismissed: true };
	const alone = await decide([dismissed]);
	const withAnother = await decide([dismissed, { ...approved, author: "reed" }]);
	assert.equal(alone.reviewCheck.outcome, "COULD_NOT_DETERMINE");
	assert.equal(withAnother.reviewCheck.outcome, "MET");
});

void test("a decision tied with the merge cannot settle the order", async () => {
	const { reviewCheck } = await decide([{ ...approved, submittedAt: merge }], true);
	assert.equal(reviewCheck.outcome, "COULD_NOT_DETERMINE");
});

void test("a bot or the author's own decision cannot approve or block", async () => {
	const noHuman = await decide([
		{ ...approved, author: "nori" },
		{ ...approved, bot: true },
	]);
	const onlyHumanApproval = await decide([approved, { ...request, bot: true }]);
	assert.equal(noHuman.reviewCheck.outcome, "COULD_NOT_DETERMINE");
	assert.equal(onlyHumanApproval.reviewCheck.outcome, "MET");
});

void test("an approval by someone else leaves a dated request standing and an undated request open", async () => {
	const known = await decide([approved, request]);
	assert.equal(known.reviewCheck.outcome, "NOT_MET");
	assert.equal(known.reviewCheck.findings[0]?.severity, "MAJOR");
	const unknown = await decide([approved, { ...request, submittedAt: undefined }]);
	assert.equal(unknown.reviewCheck.outcome, "COULD_NOT_DETERMINE");
});

void test("a comment by the reviewer does not cancel a standing approval", async () => {
	const { reviewCheck } = await decide([
		{ ...approved, submittedAt: "2026-03-01T09:00:00Z" },
		{ ...approved, state: "COMMENTED" },
	]);
	assert.equal(reviewCheck.outcome, "MET");
});

void test("a dismissal that could have been a request stays ambiguous regardless of the change URL", async () => {
	const { reviewCheck } = await run({
		metadata: { pr_url: "https://forge.example/team/app/-/merge_requests/7" },
		records: {
			"review_threads.json": {
				threads: [],
				reviewDecisions: [approved, { ...request, state: "DISMISSED" }],
			},
		},
	});
	assert.equal(reviewCheck.outcome, "COULD_NOT_DETERMINE");
});

void test("a record that is not captured cannot be judged as an empty history", async () => {
	const missing = await run({});
	assert.equal(missing.reviewCheck.outcome, "COULD_NOT_DETERMINE");
	const open = await run({ metadata: { is_merged: false, state: "OPEN" } });
	assert.equal(open.reviewCheck.outcome, "DOES_NOT_APPLY");
});

void test("a decision without a known account can neither approve nor stand as a request", async () => {
	const unknownApproval = await decide([{ ...approved, author: undefined }], true);
	const unknownRequest = await decide([{ ...request, author: undefined }], true);
	const withKnown = await decide([approved, { ...request, author: undefined }]);
	assert.equal(unknownApproval.reviewCheck.outcome, "COULD_NOT_DETERMINE");
	assert.equal(unknownRequest.reviewCheck.outcome, "COULD_NOT_DETERMINE");
	assert.equal(withKnown.reviewCheck.outcome, "COULD_NOT_DETERMINE");
});

void test("no recorded approval is a lapse only when the history covers the merge", async () => {
	const capturedHistory = await decide([{ ...approved, submittedAt: after }], true);
	assert.equal(capturedHistory.reviewCheck.outcome, "NOT_MET");
	assert.equal(capturedHistory.reviewCheck.findings[0]?.severity, "MINOR");
	const snapshot = await decide([{ ...approved, submittedAt: after }], false);
	assert.equal(snapshot.reviewCheck.outcome, "COULD_NOT_DETERMINE");
});

void test("a captured account id excludes the author’s earlier login", async () => {
	const { reviewCheck } = await run({
		metadata: { author_id: 17 },
		records: {
			"review_threads.json": {
				threads: [],
				reviewDecisions: [{ ...approved, authorId: 17, author: "old-nori" }],
				decisionHistoryComplete: true,
			},
		},
	});
	assert.equal(reviewCheck.outcome, "NOT_MET");
});
