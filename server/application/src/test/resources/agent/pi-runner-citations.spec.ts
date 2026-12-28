import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { mkdirSync, mkdtempSync, readFileSync, realpathSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import nodePath from "node:path";
import { after, test } from "node:test";

import { z } from "../../../../../../docker/agents/practice-scripts/lib/core/practice-script.ts";
import {
	capturedLines,
	field,
	preparingProgram,
	readJsonFile,
	runRunner,
	type SessionScript,
	type StagedPractice,
	stagePractices,
	toldTheModel,
} from "./program-host-runner.ts";

const HEAD = "a".repeat(40);
const OLDER = "c".repeat(40);
const TREE = "scm.repository.tree";
const DIFF = "scm.pull-request.diff";
const CORE = "scm.pull-request.core";
const text = "class Auth {\n  insecure();\n}\n";
const olderText = "class Auth {\n  legacy();\n}\n";
const sha256 = (content: string) => createHash("sha256").update(content).digest("hex");

/**
 * A workspace whose practices share one run: the runner judges each practice's citations alone. Node calls `after` as
 * soon as no registered test is left, so both runs of this file end before it registers its first test.
 */
function newWorkspace(prefix: string): string {
	const root = realpathSync(mkdtempSync(nodePath.join(tmpdir(), prefix)));
	after(() => rmSync(root, { recursive: true, force: true }));
	return root;
}

function writeIn(root: string, path: string, content: string): void {
	mkdirSync(nodePath.dirname(nodePath.join(root, path)), { recursive: true });
	writeFileSync(nodePath.join(root, path), content);
}

/** What one practice of a finished run kept, and what its session was told. */
function outcomeIn(root: string, slug: string) {
	const results = field(readJsonFile(root, "out/result.json"), "results");
	assert.ok(Array.isArray(results));
	return {
		results: results.filter((result: unknown) => field(result, "practiceSlug") === slug),
		said: toldTheModel(root, slug),
	};
}

const cwd = newWorkspace("pi-citation-");
const citing: StagedPractice[] = [];

/** Its input is generated preparation, which a citation must not name as evidence. */
const PREPARING_PROGRAM = preparingProgram(
	'return { facts: { commitSubject: "Add authentication" } };',
);

/** Adds a practice whose session submits one problem with this one citation, and gives its slug. */
function cites(citation: Record<string, unknown>, program?: string): string {
	const slug = `cites-${citing.length}`;
	const candidate = {
		outcome: "NOT_MET",
		summary: "Authentication call is insecure",
		explanation: "The call uses insecure().",
		citations: [],
		evidence: {},
		problems: [
			{
				severity: "MAJOR",
				summary: "Authentication call is insecure",
				explanation: "The call uses insecure().",
				citations: [citation],
				basis: {
					type: "duty",
					event: 0,
					criterionQuote: "Added authentication calls use checked(), not insecure().",
					explanation: "The cited authentication call does not use checked().",
				},
			},
		],
	};
	citing.push({
		slug,
		session: { submits: [candidate] },
		...(program === undefined ? {} : { program }),
	});
	return slug;
}

const ACCEPTED = (
	[
		["repository-relative file", { path: "src/Auth.java", startLine: 2, quote: "insecure();" }],
		["checkout path", { path: "repos/primary/src/Auth.java", startLine: 2, quote: "insecure();" }],
		[
			"absolute sandbox path",
			{
				path: nodePath.join(cwd, "repos/primary/src/Auth.java"),
				startLine: 2,
				quote: "insecure();",
			},
		],
		[
			"repository file with the live HEAD alias",
			{
				sourceKind: TREE,
				sourcePath: ".git/HEAD",
				path: "src/Auth.java",
				startLine: 2,
				quote: "insecure();",
			},
		],
		["captured plaintext file", { path: "evidence/auth.txt", startLine: 2, quote: "insecure();" }],
		["captured logical text", { path: "thread/message", startLine: 2, quote: "insecure();" }],
		[
			"captured plaintext record",
			{ path: "evidence/message.txt", startLine: 2, quote: "insecure();" },
		],
		["captured record", { path: "evidence/metadata.json", startLine: 1, quote: "Add login" }],
		[
			"record source with a short path",
			{
				sourcePath: "evidence/metadata.json",
				path: "metadata.json",
				startLine: 1,
				quote: "Add login",
			},
		],
		[
			"diff source and physical line",
			{
				sourcePath: "work/change/diff.patch",
				path: "src/Auth.java",
				startLine: 5,
				quote: "+ insecure();",
			},
		],
		["diff view alone", { path: "work/change/diff.patch", startLine: 5, quote: "+ insecure();" }],
	] satisfies [string, Record<string, unknown>][]
).map(([name, citation]) => ({ name, slug: cites(citation) }));

// The live call cited three lines of git log as .git/HEAD. Keep its shape, with synthetic text and SHA.
const GIT_LOG = cites({
	sourceKind: TREE,
	sourcePath: ".git/HEAD",
	path: ".git/HEAD",
	commit: HEAD,
	startLine: 1,
	endLine: 3,
	quote: `commit ${HEAD}\n    Add authentication\n    Add checked helper`,
});
/** The examples that a refusal gives. Each is also submitted, so an example that the runner refuses is a failure. */
const COMMIT_EXAMPLE = { path: "evidence/commits.json", startLine: 3, quote: HEAD };
const COMMIT_EXAMPLE_SENT = cites(COMMIT_EXAMPLE);
const WRONG_QUOTE = cites({ path: "src/Auth.java", startLine: 2, quote: "insecure(user);" });
const QUOTE_EXAMPLE = {
	sourceKind: TREE,
	sourcePath: "repos/primary/.git/HEAD",
	path: "src/Auth.java",
	commit: HEAD,
	startLine: 2,
	endLine: 2,
	quote: "  insecure();",
};
const QUOTE_EXAMPLE_SENT = cites(QUOTE_EXAMPLE);

const generatedInput = (path: string) => ({
	path,
	startLine: 3,
	quote: '"commitSubject": "Add authentication"',
});
/** The generated input of the practice that is added next. */
const nextInput = () => `work/review-input/cites-${citing.length}.json`;
const GENERATED = cites(generatedInput(nextInput()), PREPARING_PROGRAM);
const GENERATED_ABSOLUTE = cites(
	generatedInput(nodePath.join(cwd, nextInput())),
	PREPARING_PROGRAM,
);
const PREPARED_CAPTURED = cites(
	{ path: "evidence/commits.json", startLine: 4, quote: '"message": "Add authentication"' },
	PREPARING_PROGRAM,
);
const PREPARED_MISSING = cites(
	{ path: "src/Missing.java", startLine: 1, quote: "missing();" },
	PREPARING_PROGRAM,
);

// The live shape: optional identities omitted, the changed file, its side, lines and quote supplied. The capture
// registers the changed text of Login.java, and of no other file.
const CHANGED_LINE = {
	path: "src/Login.java",
	side: "NEW",
	startLine: 10,
	endLine: 10,
	quote: "insecure();",
};
const CHANGED = cites(CHANGED_LINE);
const CHANGED_UNREGISTERED = cites({ ...CHANGED_LINE, path: "src/Auth.java" });
const CHANGED_AS_REPOSITORY = cites({ ...CHANGED_LINE, sourceKind: TREE });
const CHANGED_WRONG_QUOTE = cites({ ...CHANGED_LINE, quote: "checked(token);" });
const REPEATED_DIFF_QUOTE = cites({
	path: "work/change/diff.patch",
	startLine: 10,
	quote: "+ insecure();",
});
const OUTSIDE = cites({ path: "/etc/passwd", startLine: 1, quote: "root" });

const PROHIBITED = [
	{ path: "src/Auth.java", startLine: 2, quote: "insecure();", side: "OLD" },
	{ path: "thread/message", startLine: 2, quote: "insecure();", side: "OLD" },
	{ path: "evidence/metadata.json", startLine: 1, quote: "Add login", commit: HEAD },
].map((citation) => ({
	citation,
	slug: cites(citation),
	falseQuote: cites({ ...citation, quote: "checked(token);" }),
}));
const threadMessage = {
	path: "thread/message",
	startLine: 2,
	quote: "insecure();",
	side: "OLD",
	commit: HEAD,
};
const THREAD_MESSAGE = cites(threadMessage);
const THREAD_AS_REPOSITORY = cites({ ...threadMessage, sourceKind: TREE });

// Session.java is captured at two commits.
const AT_THE_HEAD = cites({ path: "src/Session.java", startLine: 2, quote: "insecure();" });
const AT_AN_OLDER_COMMIT = cites({
	path: "src/Session.java",
	startLine: 2,
	quote: "legacy();",
	commit: OLDER,
});

stagePractices(cwd, citing);
writeIn(cwd, "repos/primary/.git/HEAD", HEAD);
writeIn(
	cwd,
	"work/change/diff.patch",
	(
		[
			["Auth", 10],
			["Other", 20],
			["Login", 10],
		] as const
	)
		.map(
			([file, line]) =>
				`diff --git a/src/${file}.java b/src/${file}.java\n--- a/src/${file}.java\n+++ b/src/${file}.java\n@@ -${line},0 +${line},1 @@\n[L${line}] + insecure();\n`,
		)
		.join(""),
);
writeIn(
	cwd,
	"evidence/commits.json",
	JSON.stringify([{ sha: HEAD, message: "Add authentication" }], null, 2),
);
for (const file of ["Auth", "Login", "Session"]) {
	writeIn(cwd, `repos/primary/src/${file}.java`, text);
}
const citableText = (
	source: string,
	path: string,
	commit: string | null,
	stagedPath: string,
	content = text,
) => {
	writeIn(cwd, stagedPath, content);
	return { source, path, side: "NEW", commit, stagedPath, sha256: sha256(content) };
};
writeIn(
	cwd,
	"evidence/manifest.json",
	JSON.stringify({
		files: [
			{ kind: CORE, file: { path: "evidence/metadata.json" } },
			{ kind: DIFF, file: { path: "evidence/change.json" } },
			{ kind: TREE, file: { path: "repos/primary/.git/HEAD" } },
			{ kind: TREE, file: { path: "repos/primary/.git/hephaestus-captured-refs" } },
			{ kind: CORE, file: { path: "evidence/commits.json" } },
		],
		sources: [
			{
				kind: CORE,
				state: { availability: "AVAILABLE" },
				citation: { side: "FORBIDDEN", commit: "FORBIDDEN" },
			},
			{
				kind: DIFF,
				state: { availability: "AVAILABLE" },
				citation: { side: "REQUIRED", commit: "OPTIONAL" },
			},
			{
				kind: TREE,
				state: { availability: "AVAILABLE" },
				citation: { side: "FORBIDDEN", commit: "OPTIONAL" },
			},
		],
		citableTexts: [
			citableText(CORE, "thread/message", null, "evidence/message.txt"),
			citableText(TREE, "src/Auth.java", HEAD, "evidence/auth.txt"),
			citableText(TREE, "src/Login.java", HEAD, "evidence/login.txt"),
			// The changed file's NEW text, as a change capture registers it.
			citableText(DIFF, "src/Login.java", null, "evidence/login-changed.txt"),
			citableText(TREE, "src/Session.java", HEAD, "evidence/session.txt"),
			citableText(TREE, "src/Session.java", OLDER, "evidence/session-older.txt", olderText),
		],
	}),
);
const exit = await runRunner(cwd, {});

const BOARD = "design.work.elements";
const BOARD_TEXT = "evidence/snapshot/main.txt";

// The b517a490e7 snapshot that the live Design reviews of drill-design-labels read (12-06 and 12-08), on a synthetic
// board: every line is one element, and the Button frame and its text "Borrow" are two elements on lines 8 and 9.
const LIVE_DESIGN_SNAPSHOT = [
	"Borrow journey",
	"Borrow screen",
	"Borrow a lunch box",
	"Return by Friday",
	"Lunch box photo",
	"Artwork",
	"Lunch box outline",
	"Button",
	"Borrow",
	"Return badge",
	"Badges",
	"Tone: Green",
	"Reusable",
	"Leaf",
	"Icon / Leaf",
	"Badges",
	"Tone=Green",
	"Marks a reusable item.",
	"Use on the borrow screen.",
].join("\n");
const LIVE_LINES = LIVE_DESIGN_SNAPSHOT.split("\n");

function boardCitation(startLine: number, endLine: number, quote: string) {
	return {
		sourceKind: BOARD,
		sourcePath: BOARD_TEXT,
		path: "context/snapshot/main.txt",
		startLine,
		endLine,
		quote,
	};
}

function labelled(citations: Record<string, unknown>[]) {
	return {
		outcome: "MET",
		summary: "The Borrow button carries the visible text label Borrow",
		explanation: "The one interactive element, the Button, is labelled Borrow.",
		citations,
		evidence: {},
	};
}

const live = z
	.object({
		candidates: z.record(z.string(), z.looseObject({ citations: z.array(z.looseObject({})) })),
	})
	.parse(JSON.parse(readFileSync(new URL("live-met-results.json", import.meta.url), "utf8")));

/** A citation as the session cites it in this workspace: the live range, or only its first line. */
function staged(citation: Record<string, unknown>, firstLine = false) {
	const startLine = Number(citation.startLine);
	const endLine = firstLine ? startLine : Number(citation.endLine);
	return boardCitation(startLine, endLine, LIVE_LINES.slice(startLine - 1, endLine).join("\n"));
}

function liveCandidate(reviewId: string, firstLine = false): Record<string, unknown> {
	const candidate = live.candidates[reviewId];
	assert.ok(candidate !== undefined, reviewId);
	const { coverage: _measured, example, ...submitted } = candidate;
	return {
		...submitted,
		citations: candidate.citations.map((citation) => staged(citation, firstLine)),
		...(isRecord(example)
			? {
					example: {
						...example,
						citation: staged(z.looseObject({}).parse(example.citation), firstLine),
					},
				}
			: {}),
	};
}

function isRecord(value: unknown): value is Record<string, unknown> {
	return typeof value === "object" && value !== null && !Array.isArray(value);
}

const NOT_ANCHORED = [
	{
		reason: "citation_element_unresolved",
		message: "The cited lines context/snapshot/main.txt:7-7 are not within exactly one element",
	},
];

/** A Met that cites one element in each citation. */
const BOUNDED = {
	outcome: "MET",
	summary: "The Borrow button carries the visible text label Borrow",
	explanation: "The Button on line 8 holds the text Borrow on line 9.",
	citations: [boardCitation(8, 8, "Button"), boardCitation(9, 9, "Borrow")],
	evidence: {},
};

const boardPractices: StagedPractice[] = [];
/** Adds a practice whose session reads the whole snapshot, which a MET needs, and then submits these results. */
function boardReview(
	submits: unknown[],
	check: Pick<SessionScript, "checkFailures" | "checkRefusals"> = {},
	program?: string,
) {
	const slug = `board-${boardPractices.length}`;
	boardPractices.push({
		slug,
		readsSources: [BOARD],
		itemKind: "design.board",
		session: { submits, bash: `cat ${BOARD_TEXT}`, ...check },
		...(program === undefined ? {} : { program }),
	});
	return slug;
}

const ACROSS_ELEMENTS = boardReview([labelled([boardCitation(8, 9, "Button\nBorrow")])]);
const FIRST_LINES = liveCandidate("74c6214f-2abd-4931-86d2-8fe9dbf95708", true);
const STILL_UNIVERSAL = {
	...FIRST_LINES,
	summary: "Each interactive element of the design carries a visible text label",
};
const REFUSED_TWICE = boardReview([FIRST_LINES, STILL_UNIVERSAL], {
	checkRefusals: NOT_ANCHORED,
});
const UNANCHORED = boardReview([labelled([boardCitation(7, 7, "Lunch box outline")]), BOUNDED], {
	checkRefusals: NOT_ANCHORED,
});
const ADMITTED = boardReview([labelled(BOUNDED.citations)]);
/** The capture of the board is partial, and the result names it as consulted. */
const CONSULTED_PARTIAL = boardReview([
	{
		outcome: "DOES_NOT_APPLY",
		summary: "The design shows no form",
		explanation: "The screen holds one button and no field.",
		citations: [boardCitation(8, 8, "Button")],
		evidence: {
			inapplicability: {
				consulted: [BOARD],
				prerequisite: "a form that takes input",
				ruledOutBy: "The text of the design names no field.",
			},
		},
	},
]);
const LIVE_MET = liveCandidate("e79c4683-c91d-45d3-8cd6-382e9c4664d6");
const SILENT_AFTER = boardReview([LIVE_MET], { checkRefusals: NOT_ANCHORED });
const SENT_AGAIN = boardReview([LIVE_MET, LIVE_MET], { checkRefusals: NOT_ANCHORED });
const CHECK_LOST_ONCE = boardReview([LIVE_MET, BOUNDED], {
	checkRefusals: NOT_ANCHORED,
	checkFailures: 1,
});
const CHECK_LOST_TWICE = boardReview([BOUNDED], {
	checkRefusals: NOT_ANCHORED,
	checkFailures: 2,
});
/** A workflow that asks for the review of its practice twice. */
const REVIEWED_AGAIN = boardReview(
	[BOUNDED, BOUNDED],
	{ checkRefusals: NOT_ANCHORED },
	`import { defineWorkflow } from "@hephaestus/practice-scripts";
export default defineWorkflow(async (ctx) => {
	await ctx.each(ctx.assignments, async (assignment) => {
		await ctx.review("check-practice", assignment);
		await ctx.review("check-again", assignment);
	});
});
`,
);

const boards = newWorkspace("pi-board-citation-");
stagePractices(boards, boardPractices);
writeIn(boards, BOARD_TEXT, `${LIVE_DESIGN_SNAPSHOT}\n`);
writeIn(
	boards,
	"evidence/manifest.json",
	JSON.stringify({
		files: [{ kind: BOARD, file: { path: BOARD_TEXT } }],
		sources: [
			{
				kind: BOARD,
				state: { availability: "AVAILABLE", completeness: "PARTIAL", limitations: ["HIDDEN"] },
				citation: { side: "FORBIDDEN", commit: "FORBIDDEN" },
			},
		],
		citableTexts: [
			{
				source: BOARD,
				path: "context/snapshot/main.txt",
				side: "NEW",
				commit: null,
				stagedPath: BOARD_TEXT,
				sha256: sha256(`${LIVE_DESIGN_SNAPSHOT}\n`),
			},
		],
	}),
);
const boardExit = await runRunner(boards, {});

const outcomeOf = (slug: string) => outcomeIn(cwd, slug);

function storedCitation(slug: string): unknown {
	const { results, said } = outcomeOf(slug);
	assert.equal(results.length, 1, said);
	const problems = field(field(results[0], "candidate"), "problems");
	assert.ok(Array.isArray(problems) && problems.length === 1);
	const citations = field(problems[0], "citations");
	assert.ok(Array.isArray(citations) && citations.length === 1);
	return citations[0];
}

/** What the session was told when the runner refused its only result. */
function refusalOf(slug: string): string {
	const { results, said } = outcomeOf(slug);
	assert.deepEqual(results, []);
	return said;
}

function exampleIn(said: string): unknown {
	const example = /Corrected citation example: (?<example>\{[^\n]*?\})\./u.exec(said)?.groups
		?.example;
	assert.ok(example !== undefined, said);
	const parsed: unknown = JSON.parse(example);
	return parsed;
}

void test("one run judges every practice's citation and ends normally", () => {
	assert.equal(exit.status, 0, exit.stderr);
});

for (const { name, slug } of ACCEPTED) {
	void test(`submit_result accepts the ${name} without internal source bookkeeping`, () => {
		const citation = storedCitation(slug);
		assert.match(outcomeOf(slug).said, /stored/u);
		if (name.includes("file") || name.includes("checkout") || name.includes("absolute")) {
			assert.partialDeepStrictEqual(citation, {
				sourceKind: TREE,
				sourcePath: "repos/primary/.git/HEAD",
				path: "src/Auth.java",
				commit: HEAD,
				startLine: 2,
				endLine: 2,
				quote: "insecure();",
			});
		}
	});
}

void test("the live Git-log-as-HEAD shape is refused with an exact captured commit citation", () => {
	const said = refusalOf(GIT_LOG);
	assert.match(said, /A Git log is not the content of \.git\/HEAD/u);
	assert.deepEqual(exampleIn(said), COMMIT_EXAMPLE);
	storedCitation(COMMIT_EXAMPLE_SENT);
});

for (const [name, slug] of [
	["generated practice input", GENERATED],
	["an absolute generated-input path", GENERATED_ABSOLUTE],
] as const) {
	void test(`${name} redirects citations to captured evidence without admitting it`, () => {
		const said = refusalOf(slug);
		assert.match(said, /generated practice preparation, not captured evidence/u);
		assert.match(said, /read\(\{"path":"evidence\/manifest\.json"\}\)/u);
		assert.doesNotMatch(said, /no such file at commit/u);
	});
}

void test("a practice with generated input can cite captured evidence", () => {
	storedCitation(PREPARED_CAPTURED);
	assert.match(outcomeOf(PREPARED_CAPTURED).said, /stored/u);
});

void test("a changed line cited with its side but no source is stored as a citation of the change", () => {
	assert.doesNotMatch(outcomeOf(CHANGED).said, /side is forbidden/u);
	assert.partialDeepStrictEqual(storedCitation(CHANGED), {
		sourceKind: DIFF,
		sourcePath: "evidence/change.json",
		path: "src/Login.java",
		side: "NEW",
		startLine: 10,
		endLine: 10,
	});
});

for (const [name, slug, path] of [
	["a file without a registered change", CHANGED_UNREGISTERED, "src/Auth.java"],
	["a named repository source", CHANGED_AS_REPOSITORY, "src/Login.java"],
] as const) {
	void test(`a side alone never makes a citation one of the change: ${name}`, () => {
		assert.deepEqual(storedCitation(slug), {
			sourceKind: TREE,
			sourcePath: "repos/primary/.git/HEAD",
			path,
			commit: HEAD,
			startLine: 2,
			endLine: 2,
			quote: "insecure();",
		});
	});
}

void test("a quote that is not the changed line is refused with a line of the change to cite", () => {
	const said = refusalOf(CHANGED_WRONG_QUOTE);
	assert.match(said, /citation does not match src\/Login\.java:10-10 \(NEW\)/u);
	assert.match(said, /Corrected citation example: .*"sourceKind":"scm\.pull-request\.diff"/u);
});

void test("a commit that the checkout does not hold says nothing about the file", () => {
	const said = refusalOf(PREPARED_MISSING);
	assert.match(said, /citation does not match src\/Missing\.java/u);
	assert.match(said, /could not be read at commit/u);
	assert.doesNotMatch(said, /generated practice preparation/u);
});

void test("a wrong repository quotation is refused and its corrected citation verifies", () => {
	const said = refusalOf(WRONG_QUOTE);
	assert.match(said, /reads .*insecure/u);
	assert.deepEqual(exampleIn(said), QUOTE_EXAMPLE);
	storedCitation(QUOTE_EXAMPLE_SENT);
});

void test("a repeated diff quote resolves the physical line's file instead of choosing another occurrence", () => {
	assert.partialDeepStrictEqual(storedCitation(REPEATED_DIFF_QUOTE), {
		sourceKind: DIFF,
		sourcePath: "evidence/change.json",
		path: "src/Other.java",
		side: "NEW",
		startLine: 20,
		endLine: 20,
		quote: " insecure();",
	});
});

void test("an absolute path outside the sandbox cannot provide evidence", () => {
	assert.match(refusalOf(OUTSIDE), /outside the captured sandbox/u);
});

for (const { citation, slug, falseQuote } of PROHIBITED) {
	void test(`a prohibited citation field on ${citation.path} is dropped with a note`, () => {
		const { said } = outcomeOf(slug);
		const dropped = citation.side === undefined ? "commit" : "side";
		assert.ok(said.includes(`dropped ${dropped} from ${citation.path}`), said);
		const stored = storedCitation(slug);
		assert.equal(field(stored, dropped), undefined);
		assert.equal(field(stored, "path"), citation.path);
		assert.equal(field(stored, "quote"), citation.quote);
	});

	void test(`dropping a prohibited field on ${citation.path} still refuses a false quote`, () => {
		assert.match(refusalOf(falseQuote), /citation does not match/u);
	});
}

void test("a forbidden commit cannot hide a captured thread message", () => {
	const { said } = outcomeOf(THREAD_MESSAGE);
	assert.match(said, /dropped side from thread\/message/u);
	assert.match(said, /dropped commit from thread\/message/u);
	assert.deepEqual(storedCitation(THREAD_MESSAGE), {
		sourceKind: CORE,
		sourcePath: "evidence/metadata.json",
		path: "thread/message",
		startLine: 2,
		endLine: 2,
		quote: "insecure();",
	});
	assert.match(
		refusalOf(THREAD_AS_REPOSITORY),
		/citation does not match thread\/message:2-2 .*repos\/primary\/\.git\/HEAD/u,
	);
});

void test("a file captured at several commits resolves an omitted commit to the reviewed head", () => {
	assert.partialDeepStrictEqual(storedCitation(AT_THE_HEAD), { commit: HEAD });
});

void test("an explicit commit still selects an older captured version of the file", () => {
	assert.partialDeepStrictEqual(storedCitation(AT_AN_OLDER_COMMIT), { commit: OLDER });
});

function boardOutcome(slug: string) {
	assert.equal(boardExit.status, 0, boardExit.stderr);
	return {
		...outcomeIn(boards, slug),
		checks: capturedLines(boards, "checked").filter((check) => {
			const results = field(field(check, "body"), "results");
			return Array.isArray(results) && field(results[0], "practiceSlug") === slug;
		}),
		corrections: field(field(readJsonFile(boards, "out/runner-debug.json"), "corrections"), slug),
	};
}

void test("a board citation across elements is kept for admission to judge", () => {
	// Admission decides where an element ends; the runner does not refuse a range before it asks.
	const kept = boardOutcome(ACROSS_ELEMENTS);

	assert.doesNotMatch(kept.said, /spans several lines/u);
	assert.equal(kept.checks.length, 1);
	assert.partialDeepStrictEqual(kept.results, [
		{ candidate: { citations: [{ startLine: 8, endLine: 9 }] } },
	]);
});

void test("a corrected result gets no second check, so staging decides on it", () => {
	const ended = boardOutcome(REFUSED_TWICE);

	assert.equal(ended.checks.length, 1, "a practice has one correction");
	assert.match(
		ended.said,
		new RegExp(
			`refused — admission would withhold this result[^]*${REFUSED_TWICE}: revised\\.`,
			"u",
		),
	);
	// Staging admits or withholds what the session kept; the server applies its checks again.
	assert.partialDeepStrictEqual(ended.results, [
		{ candidate: { outcome: "MET", summary: STILL_UNIVERSAL.summary } },
	]);
});

void test("a citation that admission cannot anchor on one element is corrected once and kept", () => {
	const ended = boardOutcome(UNANCHORED);

	assert.match(
		ended.said,
		/`citation_element_unresolved`: The cited lines context\/snapshot\/main\.txt:7-7/u,
	);
	assert.match(ended.said, /Cite within one element, in every citation that the refusal names/u);
	assert.equal(ended.checks.length, 1);
	assert.deepEqual(ended.corrections, [["citation_element_unresolved"]]);
	assert.partialDeepStrictEqual(ended.results, [
		{
			candidate: {
				outcome: "MET",
				citations: [
					{ startLine: 8, endLine: 8 },
					{ startLine: 9, endLine: 9 },
				],
			},
		},
	]);
});

void test("a result that admission would admit is kept at once", () => {
	const ended = boardOutcome(ADMITTED);

	assert.equal(ended.checks.length, 1);
	assert.doesNotMatch(ended.said, /admission would withhold/u);
	assert.equal(ended.corrections, undefined);
	assert.equal(ended.results.length, 1, ended.said);
});

void test("a practice of a board gets one review", () => {
	assert.equal(boardExit.status, 0, boardExit.stderr);
	const started = capturedLines(boards, "model-start").map((call) => field(call, "slug"));

	assert.equal(started.filter((slug) => slug === ADMITTED).length, 1);
});

void test("a result that names a source captured only in part as consulted is kept", () => {
	const ended = boardOutcome(CONSULTED_PARTIAL);

	assert.partialDeepStrictEqual(ended.results, [{ candidate: { outcome: "DOES_NOT_APPLY" } }]);
	assert.equal(ended.corrections, undefined);
});

void test("a session that sends nothing after its correction is staged with the checked result", () => {
	const ended = boardOutcome(SILENT_AFTER);

	assert.equal(ended.checks.length, 1);
	// Staging records admission's refusal of this Met; the practice is no runtime non-result.
	assert.partialDeepStrictEqual(ended.results, [
		{ candidate: { outcome: "MET", summary: LIVE_MET.summary } },
	]);
});

void test("the same result sent again after its correction reaches staging", () => {
	const ended = boardOutcome(SENT_AGAIN);

	assert.doesNotMatch(ended.said, /identical to a result this turn already refused/u);
	assert.doesNotMatch(ended.said, /were refused; no more are accepted/u);
	assert.equal(ended.checks.length, 1);
	assert.partialDeepStrictEqual(ended.results, [
		{ candidate: { outcome: "MET", summary: LIVE_MET.summary } },
	]);
});

void test("each review of a practice that its workflow reviews twice gets one correction", () => {
	const ended = boardOutcome(REVIEWED_AGAIN);

	assert.equal(ended.checks.length, 2, ended.said);
	assert.deepEqual(ended.corrections, [
		["citation_element_unresolved"],
		["citation_element_unresolved"],
	]);
	assert.partialDeepStrictEqual(ended.results, [{ candidate: { summary: BOUNDED.summary } }]);
});

void test("a check whose answer is lost is sent once more and keeps its correction", () => {
	const ended = boardOutcome(CHECK_LOST_ONCE);

	assert.equal(ended.checks.length, 2, "the runner sends the same check once more");
	assert.deepEqual(ended.checks[0], ended.checks[1]);
	assert.match(ended.said, /admission would withhold this result — `citation_element_unresolved`/u);
	assert.deepEqual(ended.corrections, [["citation_element_unresolved"]]);
	assert.partialDeepStrictEqual(ended.results, [{ candidate: { summary: BOUNDED.summary } }]);
});

void test("a check that gets no answer twice leaves the result to staging", () => {
	const ended = boardOutcome(CHECK_LOST_TWICE);

	assert.equal(ended.checks.length, 2);
	assert.doesNotMatch(ended.said, /admission would withhold/u);
	assert.equal(ended.corrections, undefined);
	assert.partialDeepStrictEqual(ended.results, [{ candidate: { outcome: "MET" } }]);
});
