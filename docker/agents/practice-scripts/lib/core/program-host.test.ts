import assert from "node:assert/strict";
import { once } from "node:events";
import { copyFile, mkdir, mkdtemp, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { after, describe, test } from "node:test";

import { parseDiff } from "../../kits/scm/diff-parser.ts";
import { requested } from "../../run-bundled.ts";
import { executionEntrySchema, practiceInputsSchema, type Candidate } from "./contract.ts";
import { EvidenceReader, noReceipts } from "./evidence-reader.ts";
import type { JobFiles, ReadRequest } from "./ipc.ts";
import { UnratedError } from "./practice-script.ts";
import {
	checkProgramAnswer,
	notReached,
	requiredSources as sourcesOf,
	runPracticeReview,
	withProgramReads,
	type ProgramOutcome,
	type RequiredSource,
} from "./program-host.ts";

const HEAD = "0".repeat(40);
const BASE = "b".repeat(40);
const CHANGE = parseDiff(
	[
		"diff --git a/src/cart.ts b/src/cart.ts",
		"--- a/src/cart.ts",
		"+++ b/src/cart.ts",
		"@@ -1,1 +1,8 @@",
		" export class Cart {",
		"+  // increment the item count by one",
		"+  count += 1;",
		"+  // retry once: the payment API drops the first call after an idle period",
		"+  await pay(order).catch(() => pay(order));",
		"+  // TODO clean this up",
		"+  const legacy = true;",
		"+}",
	].join("\n"),
);

const FILES: JobFiles = {
	head: { commit: HEAD },
	change: { base: BASE, head: HEAD, files: CHANGE },
};

const REVIEWED: Candidate = {
	outcome: "COULD_NOT_DETERMINE",
	summary: "The review leaves the practice open",
	explanation: "The fake review answers every review with this result.",
	citations: [
		{
			sourceKind: "scm.pull-request.core",
			sourcePath: "context/metadata.json",
			path: "context/metadata.json",
			startLine: 36,
			endLine: 36,
			quote: '  "changed_files": 1,',
		},
	],
	evidence: {
		openQuestions: [
			{ openQuestion: "What would the review decide?", wouldSettleIt: "A review session." },
		],
	},
	coverage: {
		source: "host",
		reads: 3,
		truncatedReads: 0,
		failedReads: 0,
		receipts: [],
		complete: true,
	},
};

const root = await mkdtemp(path.join(tmpdir(), "program-host-"));
after(async () => rm(root, { recursive: true, force: true }));
const repo = path.join(root, "repo");
const contextDir = path.join(root, "context");
await mkdir(repo);
await mkdir(contextDir);
await writeFile(path.join(repo, "notes.txt"), "hay\nneedle\n");
await copyFile(
	path.join(import.meta.dirname, "../../fixtures/pull-request-metadata.json"),
	path.join(contextDir, "metadata.json"),
);

function evidence() {
	const receipts = noReceipts();
	const reader = new EvidenceReader(
		{
			repo,
			headRevision: HEAD,
			treeSourceFile: "repos/reviewed/.git/HEAD",
			contextDir,
			contextReference: "context",
			change: { base: BASE, head: HEAD, files: CHANGE },
			sourceKindOf: (file) =>
				file === "context/metadata.json" ? "scm.pull-request.core" : undefined,
		},
		receipts,
	);
	return { reader, receipts };
}

const RECORD: ReadRequest = { op: "record", name: "metadata.json" };
const FAILED_READ: ReadRequest = { op: "record", name: ".." };
const FAILED_CITE: ReadRequest = {
	op: "cite",
	source: "record",
	name: "review_threads.json",
	startLine: 1,
};
const NOT_CAPTURED: ReadRequest = { op: "record", name: "review_threads.json" };

const cited = REVIEWED.citations;
const [quoted] = cited;
const MET = {
	outcome: "MET",
	summary: "Met",
	explanation: "The record shows it.",
	citations: cited,
	evidence: {},
};
const NOT_MET = {
	outcome: "NOT_MET",
	summary: "The change is too large",
	explanation: "The record counts the changed files.",
	citations: [],
	evidence: {},
	problems: [
		{
			severity: "MINOR",
			summary: "Too many changed files",
			explanation: "The record states the count.",
			citations: cited,
			basis: { type: "state", explanation: "The pull request has this state." },
		},
	],
};
const OPEN = {
	outcome: "COULD_NOT_DETERMINE",
	summary: "The read failed",
	explanation: "The program could not read a source.",
	citations: cited,
	evidence: { openQuestions: [{ openQuestion: "What does it say?", wouldSettleIt: "A read." }] },
};
const DOES_NOT_APPLY = {
	outcome: "DOES_NOT_APPLY",
	summary: "No view changed",
	explanation: "No changed file is a view.",
	citations: cited,
	evidence: {
		inapplicability: {
			consulted: ["scm.pull-request.core"],
			prerequisite: "user interface files",
			ruledOutBy: "No changed file is a view.",
		},
	},
};

/** What the host makes of an answer that code gave after these reads. */
async function decide(
	answer: unknown,
	reads: readonly ReadRequest[],
	options: { requiredSources?: RequiredSource[]; returned?: Candidate[] } = {},
) {
	const { reader, receipts } = evidence();
	for (const request of reads) {
		await reader.answer(request).catch(() => undefined);
	}
	const checked = checkProgramAnswer(
		answer,
		{ kind: "ITEM", item: { id: "1", kind: "scm.pull_request" }, version: HEAD },
		FILES,
		{ reader, receipts, requiredSources: options.requiredSources ?? [] },
		options.returned ?? [],
	);
	return { candidate: undefined, stopReason: null, error: "", readReceipts: [], ...checked };
}

const incomplete = { stopReason: "unread-evidence", candidate: undefined } as const;

function reportEntry(slug: string, outcome: ProgramOutcome) {
	return executionEntrySchema.parse({
		practiceSlug: slug,
		program: outcome.program,
		status: outcome.status,
		stopReason: outcome.stopReason,
		...(outcome.error === undefined ? {} : { error: outcome.error.slice(0, 500) }),
		calls: outcome.calls,
		coverageReached: outcome.coverageReached,
		startedAgoMs:
			outcome.startedAt === null ? null : Math.round(performance.now() - outcome.startedAt),
		durationMs: outcome.durationMs,
	});
}

/** A search of the whole checkout for `pattern` that ran to the end. */
const searched = (pattern: string, matches = 0) => ({
	sourceKind: "scm.repository.tree",
	sourcePath: "repos/reviewed/.git/HEAD",
	path: ".",
	version: HEAD,
	status: "SEARCHED" as const,
	pattern,
	matches,
});

void test("an extracted string stays required without its own record in the same source", () => {
	const source = "scm.pull-request.core";
	const stagedPath = "context/citable-records/scm.pull-request.core/title.txt";
	const title = "evidence/metadata.json#/title";
	const captured = new Map([
		[stagedPath, source],
		["evidence/metadata.json", source],
	]);
	const { requiredSources: required } = sourcesOf([source], captured, [
		{ source, stagedPath, path: title },
		{
			source: "scm.pull-request.checks",
			path: "evidence/metadata.json",
			stagedPath: "checks.json",
		},
	]);
	assert.deepEqual(required, [
		{ sourceKind: source, sourcePath: stagedPath },
		{ sourceKind: source, sourcePath: "evidence/metadata.json" },
	]);
});

const searches = ({ readReceipts }: { readReceipts: readonly { status: string }[] }) =>
	readReceipts.filter(({ status }) => status === "SEARCHED");

void describe("an answer that code decided", () => {
	void test("keeps its result when code read what it decides from", async () => {
		const { candidate, error } = await decide(NOT_MET, [RECORD]);
		assert.equal(error, "");
		assert.partialDeepStrictEqual(candidate, {
			outcome: "NOT_MET",
			coverage: { source: "host", reads: 1, complete: true },
		});
	});

	void test("cannot type its own coverage", async () => {
		const coverage = { source: "claimed", selected: 1, checked: 1, total: 1, complete: true };
		const { stopReason, error } = await decide({ ...MET, coverage }, [RECORD]);
		assert.equal(stopReason, "invalid-candidate");
		assert.match(error, /coverage/u);
	});

	void test("cannot carry the coverage of a review that did not return it", async () => {
		assert.deepEqual(await decide(REVIEWED, []), {
			...incomplete,
			stopReason: "invalid-candidate",
			error: "the result carries host coverage that no review of this practice returned",
			readReceipts: [],
		});
	});

	void test("gets no MET from a source that code cited and did not read", async () => {
		const refused = await decide(MET, []);
		assert.partialDeepStrictEqual(refused, incomplete);
		assert.match(refused.error, /^met_coverage_incomplete:/u);
	});

	void test("gets no MET until code reads each source that its practice requires", async () => {
		const { reader } = evidence();
		const found = await reader.answer({
			op: "cite",
			source: "change",
			path: "src/cart.ts",
			side: "NEW",
			startLine: 2,
		});
		const answer = { ...MET, citations: [found] };
		const requiredSources = [{ sourceKind: quoted.sourceKind, sourcePath: quoted.sourcePath }];
		const unread = await decide(answer, [], { requiredSources });
		assert.match(unread.error, /^met_coverage_incomplete:/u);
		const read = await decide(answer, [RECORD], { requiredSources });
		assert.partialDeepStrictEqual(read.candidate, {
			outcome: "MET",
			coverage: { source: "host", complete: true },
		});
	});

	void test("a search proves an absence only for the decision that ran it", async () => {
		const session = searched("ControllerAdvice");
		const reads: ReadRequest[] = [{ op: "grep", pattern: "needle" }, RECORD];
		const review: Candidate = {
			...REVIEWED,
			coverage: { ...REVIEWED.coverage, receipts: [session] },
		};
		// The review's unchanged result keeps its own search, never the search of the code.
		assert.deepEqual(searches(await decide(review, reads, { returned: [review] })), [session]);
		// A result that code decided keeps the code's search, never a review's.
		assert.deepEqual(searches(await decide(MET, reads, { returned: [review] })), [
			searched("needle", 1),
		]);
	});

	// The host refuses before it looks at the outcome, so each cause comes with another outcome.
	for (const [answer, cause, read, reason] of [
		[NOT_MET, "a failed read", FAILED_READ, /1 of its reads failed/u],
		[OPEN, "a failed citation", FAILED_CITE, /1 of its reads failed/u],
		[MET, "a record that was not captured", NOT_CAPTURED, /review_threads\.json/u],
	] as const) {
		void test(`${answer.outcome} after ${cause} is refused with its own reason`, async () => {
			const refused = await decide(answer, [read, RECORD]);
			assert.partialDeepStrictEqual(refused, incomplete);
			assert.match(refused.error, reason);
		});
	}

	for (const [cause, read] of [
		["a cut search", { op: "grep", pattern: "a|e", maxResults: 1 }],
		["a cut read", { op: "read", path: "notes.txt", maxLines: 1 }],
	] as const) {
		void test(`after ${cause} keeps only what does not claim an absence`, async () => {
			const reads = [read, RECORD];
			const met = await decide(MET, reads);
			assert.match(met.error, /^met_coverage_incomplete:/u);
			const inapplicable = await decide(DOES_NOT_APPLY, reads);
			assert.match(inapplicable.error, /complete coverage/u);
			assert.partialDeepStrictEqual(await decide(NOT_MET, reads), {
				candidate: { outcome: "NOT_MET", coverage: { complete: false } },
			});
		});
	}

	void test("can use the fact that the captured tree does not hold a file", async () => {
		const { candidate } = await decide(DOES_NOT_APPLY, [
			{ op: "read", path: "no-such-file.txt" },
			RECORD,
		]);
		assert.partialDeepStrictEqual(candidate, {
			outcome: "DOES_NOT_APPLY",
			coverage: { complete: true },
		});
	});
});

const reviewed = (answer: object) =>
	// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- The host parses what it is given here.
	({ ...answer, coverage: REVIEWED.coverage }) as Candidate;

void describe("a review after a failed read of the workflow", () => {
	const failed = { reads: 1, truncatedReads: 0, failedReads: 1 };
	void test("keeps its Not met, and its coverage says what failed", () => {
		const checked = withProgramReads(reviewed(NOT_MET), failed, []);
		assert.ok("candidate" in checked);
		assert.partialDeepStrictEqual(checked.candidate, {
			outcome: "NOT_MET",
			coverage: {
				failedReads: 1,
				complete: false,
				omitted: [{ what: "workflow reads that failed", count: 1, reason: "unavailable" }],
			},
		});
	});

	void test("gets no Met", () => {
		const checked = withProgramReads(reviewed(MET), failed, []);
		assert.ok("error" in checked);
		assert.equal(checked.stopReason, "unread-evidence");
		assert.match(checked.error, /^met_coverage_incomplete:/u);
	});
});

const review = async (
	answer: (signal: AbortSignal) => Promise<Candidate>,
	options: { deadlineMs?: number; signal?: AbortSignal } = {},
) => {
	const outcome = await runPracticeReview(
		{
			inputs: practiceInputsSchema.parse(requested()),
			files: FILES,
			deadline: Date.now() + (options.deadlineMs ?? 30_000),
		},
		{
			...evidence(),
			review: answer,
			signal: options.signal ?? new AbortController().signal,
			requiredSources: [],
		},
	);
	reportEntry("fixture", outcome);
	return outcome;
};

void describe("a review of a practice", () => {
	void test("returns the result of its session", async () => {
		assert.partialDeepStrictEqual(await review(async () => REVIEWED), {
			status: "ok",
			stopReason: null,
			candidate: REVIEWED,
			calls: { review: 1 },
			program: { kind: "builtin", digest: null },
		});
	});

	void test("that gives no result fails with the reason of its session", async () => {
		const outcome = await review(async () => {
			throw new UnratedError("off-format", "the session ended without a submitted result");
		});
		assert.partialDeepStrictEqual(outcome, {
			status: "failed",
			stopReason: "off-format",
			error: "the session ended without a submitted result",
		});
		assert.equal(outcome.candidate, undefined);
	});

	void test("that answers after its deadline supplies no candidate", async () => {
		const outcome = await review(
			async (signal) => {
				await once(signal, "abort");
				return REVIEWED;
			},
			{ deadlineMs: 100 },
		);
		assert.equal(outcome.stopReason, "deadline");
		assert.equal(outcome.candidate, undefined);
	});

	void test("that answers after cancellation supplies no candidate", async () => {
		const cancel = new AbortController();
		const outcome = await review(
			async () => {
				cancel.abort(new UnratedError("cancelled", "the attempt was cancelled"));
				return REVIEWED;
			},
			{ signal: cancel.signal },
		);
		assert.equal(outcome.stopReason, "cancelled");
		assert.equal(outcome.candidate, undefined);
	});
});

void test("a practice the host did not reach has no start and no duration", () => {
	const outcome = notReached("deadline");
	assert.deepEqual(outcome, {
		program: { kind: "builtin", digest: null },
		status: "not-reached",
		stopReason: "deadline",
		calls: { review: 0 },
		coverageReached: { reads: 0, truncatedReads: 0, failedReads: 0 },
		startedAt: null,
		durationMs: null,
	});
	reportEntry("fixture", outcome);
});
