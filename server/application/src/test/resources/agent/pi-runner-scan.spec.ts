import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import {
	existsSync,
	mkdirSync,
	mkdtempSync,
	realpathSync,
	readFileSync,
	rmSync,
	writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { after, test } from "node:test";

import { fileRecordSchema } from "../../../../../../docker/agents/practice-scripts/kits/scm/records.ts";
import { isJsonObject } from "../../../../../../docker/agents/practice-scripts/lib/core/json.ts";
import { scan } from "../../../../../../docker/agents/practice-scripts/run-bundled.ts";
import { PRACTICES_DIR } from "./golden-review-workspace.ts";
import {
	capturedLines,
	field,
	runRunner,
	type SessionScript,
	type StagedPractice,
	stagePractices,
	toldTheModel,
} from "./program-host-runner.ts";

const FILE = "Auth.ts";
const TEXT = "insecure();\n";
const CONTEXT_FILE = "Context.ts";
/** A context file whose repository path also names a file of the session's own folder. */
const COLLIDING_FILE = "Shared.ts";
const CONTEXT_TEXT = "checked(token);\n";
const SOURCE_PATH = "context/item.json";
const REPOSITORY = "repos/reviewed";
const COMMIT = "a".repeat(40);
const FILES = [
	{ path: FILE, text: TEXT },
	{ path: CONTEXT_FILE, text: CONTEXT_TEXT },
	{ path: COLLIDING_FILE, text: CONTEXT_TEXT },
];

function gitBlobId(text: string): string {
	return createHash("sha1")
		.update(`blob ${Buffer.byteLength(text)}\0`)
		.update(text)
		.digest("hex");
}

const ITEM = { ...scan(FILE).item, commitId: COMMIT, blobId: gitBlobId(TEXT) };

/** A scan's workspace, whose captured record can differ from the item that its practices are assigned. */
function stageScans(
	practices: readonly StagedPractice[],
	record: Record<string, string> = {},
): string {
	const cwd = realpathSync(mkdtempSync(path.join(tmpdir(), "pi-runner-scan-")));
	after(() => rmSync(cwd, { recursive: true, force: true }));
	stagePractices(cwd, practices);
	rmSync(path.join(cwd, "evidence"), { recursive: true });
	mkdirSync(path.join(cwd, "context"));
	mkdirSync(path.join(cwd, REPOSITORY), { recursive: true });
	const task: unknown = JSON.parse(readFileSync(path.join(cwd, "task.json"), "utf8"));
	assert.ok(isJsonObject(task));
	writeFileSync(
		path.join(cwd, "task.json"),
		JSON.stringify({
			...task,
			contextRoot: "context",
			repositoryRoot: REPOSITORY,
			manifest: "INDEX.json",
		}),
	);
	for (const file of FILES) {
		writeFileSync(path.join(cwd, REPOSITORY, file.path), file.text);
	}
	// A session file with the cited repository path must not shape the governed repair call.
	writeFileSync(path.join(cwd, COLLIDING_FILE), "unrelated\n".repeat(40));
	writeFileSync(path.join(cwd, SOURCE_PATH), JSON.stringify({ ...ITEM, ...record }));

	const inputs = scan(FILE);
	for (const { slug } of practices) {
		writeFileSync(
			path.join(cwd, PRACTICES_DIR, `${slug}.inputs.json`),
			JSON.stringify({
				...inputs,
				item: ITEM,
				practice: { ...inputs.practice, slug },
				scope: { ...inputs.scope, version: `scm.file:v1:${ITEM.blobId}:${"b".repeat(64)}` },
			}),
		);
	}
	writeFileSync(
		path.join(cwd, "catalog/practices/index.json"),
		JSON.stringify(
			practices.map(({ slug, contextPaths = [] }) => ({
				slug,
				name: "Authentication review",
				versionId: "1",
				readsSources: ["scm.repository.tree"],
				exhaustiveSources: ["scm.repository.tree"],
				contextPaths,
			})),
		),
	);
	writeFileSync(
		path.join(cwd, "INDEX.json"),
		JSON.stringify({
			itemKind: "scm.file",
			files: [SOURCE_PATH].map((witness) => ({
				kind: "scm.repository.tree",
				file: {
					path: witness,
					sha256: createHash("sha256")
						.update(readFileSync(path.join(cwd, witness)))
						.digest("hex"),
				},
			})),
			sources: [
				{
					kind: "scm.repository.tree",
					citation: { side: "FORBIDDEN", commit: "OPTIONAL" },
					state: { availability: "AVAILABLE" },
					files: [{ path: SOURCE_PATH }],
				},
			],
			citableTexts: FILES.flatMap((file) =>
				[COMMIT, null].map((version) => ({
					source: "scm.repository.tree",
					path: file.path,
					side: "NEW",
					commit: version,
					stagedPath: `${REPOSITORY}/${file.path}`,
					sha256: createHash("sha256").update(file.text).digest("hex"),
				})),
			),
		}),
	);
	assert.equal(existsSync(path.join(cwd, REPOSITORY, ".git")), false);
	assert.equal(existsSync(path.join(cwd, "context/inventory.json")), false);
	return cwd;
}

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

const ABSENCE_CLAIM = {
	outcome: "MET",
	summary: "The file is clear",
	explanation: "No other file handles this failure. This file has no place in the repository.",
	citations: [cite({ path: FILE, quote: "insecure();" }, COMMIT)],
	evidence: {},
};
const ABSENCES = [true, false].map((corrected) => {
	const slug = corrected ? "claim-corrected" : "claim-kept";
	const next = corrected
		? { ...ABSENCE_CLAIM, explanation: "The file holds one call." }
		: ABSENCE_CLAIM;
	return {
		slug,
		corrected,
		next,
		practice: reviewing(slug, { submits: [ABSENCE_CLAIM, next] }),
	};
});

const SCRIPT: StagedPractice = {
	slug: "script",
	program: `
import { definePracticeScript } from "@hephaestus/practice-scripts";
import { scm } from "@hephaestus/practice-scripts/scm";
export default definePracticeScript({
	meta: {},
	async run(input) {
		const assert = process.getBuiltinModule("node:assert/strict");
		const work = scm(input, "scm.file");
		assert.ok(work.head);
		assert.equal(work.head.commit, work.item.commitId);
		assert.equal(work.change, null);
		const file = await work.head.read(input.scope.item.path);
		assert.deepEqual(file, { status: "FOUND", text: ${JSON.stringify(TEXT)}, truncated: false });
		return {
			outcome: "MET",
			summary: "The file has captured source",
			explanation: "The assigned source is readable at its pinned commit.",
			citations: [await work.head.cite(input.scope.item.path, 1)],
			evidence: {},
		};
	},
});
`,
};

// One practice for each case: a scan reviews its practices one after the other, and judges each alone.
const cwd = stageScans([
	...[...BASES, ...CONTEXTS, ...ABSENCES].map(({ practice }) => practice),
	SCRIPT,
]);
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

for (const { slug, corrected, next } of ABSENCES) {
	void test(`a scan is asked once about a claim of what the repository lacks (corrected=${corrected})`, () => {
		const told = toldTheModel(cwd, slug);
		assert.equal(
			told.split(
				'"No other file handles this failure.", "This file has no place in the repository."',
			).length - 1,
			1,
			told,
		);
		// The result is kept also when the session leaves the claim.
		assert.equal(field(field(staged(slug), "candidate"), "explanation"), next.explanation);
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

void test("a scan script receives the pinned tree and returns a citation without Git metadata", () => {
	const result = staged(SCRIPT.slug);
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
