import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { test } from "node:test";
import { fileRecordSchema } from "../../../../../../docker/agents/practice-scripts/kits/scm/records.ts";
import { isJsonObject } from "../../../../../../docker/agents/practice-scripts/lib/core/json.ts";
import {
	capturedLines,
	decidingProgram,
	field,
	runRunner,
	type SessionScript,
	type StagedPractice,
	toldTheModel,
} from "./program-host-runner.ts";
import {
	stageScans,
	FILE,
	TEXT,
	CONTEXT_FILE,
	COLLIDING_FILE,
	SOURCE_PATH,
	COMMIT,
	ITEM,
} from "./scan-workspace.ts";

/** A practice whose session reads `scanReads`, then submits. */
const reviewing = (
	slug: string,
	session: SessionScript,
	contextPaths: readonly string[] = [],
): StagedPractice => ({ slug, contextPaths, session: { scanReads: FILE, ...session } });

const cite = (file: { path: string; quote: string }, commit?: string) => ({
	sourceKind: "scm.repository.tree",
	sourcePath: SOURCE_PATH,
	path: file.path,
	...(commit === undefined ? {} : { commit }),
	startLine: 1,
	endLine: 1,
	quote: file.quote,
});

const BASES = (
	[
		["state", true],
		["state", false],
		["introduced", true],
		["state", false, true],
		["introduced", true, true],
	] as const
).map(([basis, explicitCommit, incremental = false], index) => {
	const candidate = {
		outcome: "NOT_MET",
		summary: "Authentication uses an insecure call",
		explanation: "The pinned source calls insecure().",
		citations: [],
		evidence: {},
		problems: [
			{
				...(incremental ? { key: "insecure-call" } : {}),
				severity: "MAJOR",
				summary: "Authentication uses an insecure call",
				explanation: "The source calls insecure() without checked().",
				citations: [
					cite({ path: FILE, quote: "insecure();" }, explicitCommit ? COMMIT : undefined),
				],
				basis: {
					type: basis,
					...(basis === "introduced" ? { head: 0 } : {}),
					explanation: "The pinned file contains the insecure call.",
				},
			},
		],
	};
	const slug = `basis-${index}`;
	return {
		slug,
		basis,
		explicitCommit,
		incremental,
		candidate,
		practice: reviewing(slug, { submits: [candidate], drafts: incremental }),
	};
});

const CONTEXTS = (
	[
		[false, false],
		[true, false],
		[false, true],
		[true, true],
	] as const
).map(([readContext, collision], index) => {
	const slug = `context-${index}`;
	const contextFile = collision ? COLLIDING_FILE : CONTEXT_FILE;
	const candidate = {
		outcome: "MET",
		summary: "The file uses checked authentication",
		explanation: "The context supplies the checked authentication helper.",
		citations: [cite({ path: contextFile, quote: "checked(token);" }, COMMIT)],
		evidence: {},
	};
	return {
		slug,
		readContext,
		collision,
		contextFile,
		practice: reviewing(
			slug,
			{ submits: [candidate], scanReads: readContext ? contextFile : FILE },
			[contextFile],
		),
	};
});

const PACKAGE: StagedPractice = {
	slug: "package",
	program: decidingProgram(
		`
		const assert = process.getBuiltinModule("node:assert/strict");
		const work = scm(from, "scm.file");
		assert.ok(work.head);
		assert.equal(work.head.commit, work.item.commitId);
		assert.equal(work.change, null);
		const file = await work.head.read(from.scope.item.path);
		assert.deepEqual(file, { status: "FOUND", text: ${JSON.stringify(TEXT)}, truncated: false });
		return {
			outcome: "MET",
			summary: "The file has captured source",
			explanation: "The assigned source is readable at its pinned commit.",
			citations: [await work.head.cite(from.scope.item.path, 1)],
			evidence: {},
		};`,
		'import { scm } from "@hephaestus/practice-scripts/scm";',
	),
};

// One practice for each case: a scan reviews its practices one after the other, and judges each alone.
const cwd = stageScans([...[...BASES, ...CONTEXTS].map(({ practice }) => practice), PACKAGE]);
const exit = await runRunner(cwd, {});

/** The one staging request of a practice: its result, or nothing when the run staged it without one. */
function staged(slug: string): unknown {
	const requests = capturedLines(cwd, "staging")
		.map((entry) => field(entry, "body"))
		.filter((body) =>
			[field(body, "results"), field(body, "nonResults")].some(
				(outcomes) =>
					Array.isArray(outcomes) &&
					outcomes.some((outcome: unknown) => field(outcome, "practiceSlug") === slug),
			),
		);
	assert.equal(requests.length, 1, `${slug} is staged once\n${exit.stderr}`);
	const results = field(requests[0], "results");
	assert.ok(Array.isArray(results));
	return results[0];
}

void test("a scan whose practices each end with a result or a refusal completes", () => {
	assert.equal(exit.status, 0, exit.stderr);
	assert.equal(capturedLines(cwd, "admission").length, 1);
});

for (const { slug, basis, explicitCommit, incremental, candidate } of BASES) {
	void test(`SCAN ${basis === "state" ? "admits state with complete pinned-file receipts" : "rejects introduced basis"} through tool validation (explicit commit=${explicitCommit}, incremental=${incremental})`, () => {
		assert.deepEqual(
			capturedLines(cwd, "scan-read").find((line) => field(line, "slug") === slug),
			{
				slug,
				reply: {
					content: [{ type: "text", text: TEXT }],
					details: { status: "FOUND", truncated: false },
				},
			},
			exit.stderr,
		);
		const result = staged(slug);
		if (basis === "introduced") {
			// The submission's validation, or in an incremental scan the draft's, refuses the basis.
			assert.match(
				toldTheModel(cwd, slug),
				/basis_not_allowed: problems\.0\.basis: a scan needs state basis/u,
			);
			assert.equal(result, undefined);
			return;
		}
		const submitted = field(result, "candidate");
		assert.ok(isJsonObject(submitted), toldTheModel(cwd, slug));
		const { coverage, ...measured } = submitted;
		assert.deepEqual(measured, {
			...candidate,
			problems: candidate.problems.map((problem) => ({
				...problem,
				citations: problem.citations.map((citation) => ({ ...citation, commit: COMMIT })),
			})),
		});
		assert.partialDeepStrictEqual(coverage, {
			source: "host",
			reads: 2,
			complete: true,
			failedReads: 0,
			truncatedReads: 0,
		});
		const receipts = field(coverage, "receipts");
		assert.ok(Array.isArray(receipts));
		assert.equal(receipts.length, 1);
		assert.deepEqual(field(result, "readReceipts"), receipts);
		assert.partialDeepStrictEqual(receipts[0], {
			sourceKind: "scm.repository.tree",
			sourcePath: SOURCE_PATH,
			path: FILE,
			version: COMMIT,
			status: "COMPLETE",
			startLine: 1,
			endLine: 2,
			contentDigest: createHash("sha256").update(TEXT).digest("hex"),
		});
	});
}

for (const { slug, readContext, collision, contextFile } of CONTEXTS) {
	void test(`scan MET needs a complete read of cited context (read=${readContext}, same-named session file=${collision})`, () => {
		const result = staged(slug);
		const told = toldTheModel(cwd, slug);
		if (readContext) {
			assert.equal(field(field(field(result, "candidate"), "coverage"), "complete"), true, told);
		} else {
			assert.ok(told.includes(`read(${JSON.stringify({ path: contextFile })})`), told);
			assert.doesNotMatch(told, /"path":"\w+\.ts","offset"|physical lines|Bash output/u);
			assert.equal(result, undefined);
		}
	});
}

for (const [fieldName, value] of [
	["path", "Other.ts"],
	["repositoryId", "2"],
] as const) {
	void test(`scan refuses a conflicting captured ${fieldName} (${value}) before a model session starts`, async () => {
		const conflicting = stageScans([reviewing("auth-review", {})], { [fieldName]: value });
		const refused = await runRunner(conflicting, {});
		assert.equal(refused.status, 2, refused.stderr);
		assert.match(refused.stderr, /review\.fatal error=UnratedError\.unavailable/u);
		assert.deepEqual(capturedLines(conflicting, "prompts"), []);
		assert.deepEqual(capturedLines(conflicting, "admission"), []);
	});
}

void test("a scan's captured record names its commit by its object id", () => {
	assert.ok(fileRecordSchema.safeParse(ITEM).success);
	assert.equal(fileRecordSchema.safeParse({ ...ITEM, commitId: "HEAD" }).success, false);
});

void test("a scan's package receives the pinned tree and returns a citation without Git metadata", () => {
	const result = staged(PACKAGE.slug);
	assert.ok(result !== undefined, exit.stderr);
	assert.partialDeepStrictEqual(field(result, "candidate"), {
		outcome: "MET",
		citations: [
			{
				sourceKind: "scm.repository.tree",
				sourcePath: SOURCE_PATH,
				path: FILE,
				commit: COMMIT,
				quote: "insecure();",
			},
		],
		coverage: { complete: true },
	});
});
