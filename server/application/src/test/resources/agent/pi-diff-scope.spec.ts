import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";

import {
	callsNeeded,
	chooseScope,
	indexDiff,
	scopeOpening,
} from "../../../main/resources/agent/pi-diff-scope.ts";
import { SessionReads } from "../../../main/resources/agent/pi-session-reads.ts";
import {
	DIFF_PATCH,
	parseCandidate,
} from "../../../main/resources/agent/work/practice-scripts/lib/core/contract.ts";
import { ReadRanges } from "../../../main/resources/agent/work/practice-scripts/lib/core/read-ranges.ts";

void test("the fit boundary counts native pages and keeps the recording reserve", () => {
	assert.equal(callsNeeded(1400), 12);
	assert.equal(callsNeeded(1401), 13);
});

void test("the index keeps physical ranges, including renames and files without hunks", () => {
	const index = indexDiff(
		[
			"diff --git a/old file b/new file",
			"rename from old file",
			"rename to new file",
			"@@ -9 +9 @@ login",
			"[L9] -old",
			"[L9] +new",
			"@@ -12,0 +12 @@ another",
			"[L12] +other",
			"diff --git a/logo b/logo",
			"Binary files a/logo and b/logo differ",
			"",
		].join("\n"),
	);
	assert.equal(index.lines, 10);
	const opening = scopeOpening(index);
	assert.match(opening, /"new file" 1-8 \(3 changed, 2 hunks\)/u);
	assert.match(opening, /#1 4-6 \(2 changed\) "@@ -9 \+9 @@ login"/u);
	const scope = chooseScope(index, {
		entries: [{ path: "new file", hunks: [2] }, { path: "logo" }],
		leftOut: "The first hunk concerns another practice.",
	});
	assert.deepEqual(scope.ranges, [{ start: 7, end: 10 }]);
	assert.equal(scope.linesIn, 4);
	assert.equal(scope.linesOut, 6);
	assert.throws(() => chooseScope(index, { entries: [], leftOut: "Nothing." }));
	assert.throws(
		() =>
			chooseScope(index, { entries: [{ path: "logo" }], leftOut: "One reason. Another reason." }),
		/one sentence/u,
	);
	assert.throws(() =>
		chooseScope(index, { entries: [{ path: "logo", hunks: [1] }], leftOut: "Nothing." }),
	);
});

void test("an old-path citation adds the renamed hunk without requiring the whole patch", () => {
	const index = indexDiff(
		[
			"diff --git a/old.ts b/new.ts",
			"rename from old.ts",
			"rename to new.ts",
			"@@ -9 +9 @@ login",
			"[L9] -old",
			"[L9] +new",
			"@@ -12,0 +12 @@ another",
			"[L12] +other",
			"diff --git a/logo b/logo",
			"Binary files a/logo and b/logo differ",
			"",
		].join("\n"),
	);
	const reads = new SessionReads("/workspace");
	reads.requireScope(index);
	reads.setScope(
		chooseScope(index, {
			entries: [{ path: "new.ts", hunks: [2] }],
			leftOut: "The other changes do not affect the practice.",
		}),
	);
	reads.ranges.add(DIFF_PATCH, 7, 8, index.lines);
	reads.requireCitedChanges([
		{
			sourceKind: "scm.pull-request.diff",
			sourcePath: "context/change.json",
			path: "old.ts",
			side: "OLD",
			startLine: 9,
			endLine: 9,
			quote: "old",
		},
	]);
	assert.deepEqual(reads.remaining(DIFF_PATCH), [{ start: 4, end: 6 }]);
	reads.ranges.add(DIFF_PATCH, 4, 6, index.lines);
	assert.ok(reads.hasCompleteRead(DIFF_PATCH));
});

void test("the index bounds its text and excluded paths without dropping the last file behind a long header", () => {
	const patch = Array.from(
		{ length: 220 },
		(_, i) => `diff --git a/file-${i} b/file-${i}\n@@ -1,0 +1 @@ ${"x".repeat(150)}\n[L1] +added\n`,
	).join("");
	const index = indexDiff(patch);
	const opening = scopeOpening(index);
	assert.ok(opening.length <= 32_000);
	assert.match(opening, /"file-219"/u);
	assert.match(opening, /Index truncated/u);
	const scope = chooseScope(index, {
		entries: [{ path: "file-219" }],
		leftOut: "Other files contain generated text.",
	});
	assert.equal(scope.filesOut, 219);
	assert.equal(scope.excludedPaths.length, 50);
	assert.equal(
		chooseScope(index, {
			entries: [...index.files.keys()].map((path) => ({ path })),
			leftOut: "No files are outside the scope.",
		}).ranges.length,
		220,
	);
});

void test("a scoped read leaves only the gaps inside required ranges, even before a first read", () => {
	const reads = new ReadRanges();
	reads.expect("patch", [
		{ start: 4, end: 7 },
		{ start: 12, end: 14 },
	]);
	assert.deepEqual(reads.gaps("patch"), [
		{ start: 4, end: 7 },
		{ start: 12, end: 14 },
	]);
	reads.add("patch", 6, 13, 30);
	assert.deepEqual(reads.gaps("patch"), [
		{ start: 4, end: 5 },
		{ start: 14, end: 14 },
	]);
	reads.add("patch", 1, 5, 30);
	reads.add("patch", 14, 14, 30);
	assert.equal(reads.complete("patch"), true);
});

const fixture = (file: string): unknown =>
	JSON.parse(readFileSync(new URL(`../practice-results/${file}`, import.meta.url), "utf8"));

void test("a Met needs a stored scope when the host asked the session to select one", () => {
	const missing = parseCandidate(fixture("invalid-scoped-met-missing.json"));
	assert.ok(!missing.ok);
	assert.equal(missing.reasonCode, "met_coverage_incomplete");
});

void test("the shared scoped Met needs COMPLETE receipts for every line of this patch", () => {
	const valid = fixture("scoped-met.json");
	const parsed = parseCandidate(valid);
	assert.ok(parsed.ok);
	assert.deepEqual(parsed.candidate, valid);
	const gap = parseCandidate(fixture("invalid-scoped-met-gap.json"));
	assert.ok(!gap.ok);
	assert.equal(gap.reasonCode, "coverage_inconsistent");
	const { coverage } = parsed.candidate;
	for (const change of [
		{ version: "other" },
		{ status: "TRUNCATED" },
		{ path: "other" },
		{ sourceKind: "scm.repository.tree" },
	]) {
		const receipts = coverage.receipts.map((r) => ({ ...r, ...change }));
		assert.equal(
			parseCandidate({ ...parsed.candidate, coverage: { ...coverage, receipts } }).ok,
			false,
		);
	}
});
