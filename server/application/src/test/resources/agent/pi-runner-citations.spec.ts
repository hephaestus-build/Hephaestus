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
const PREPARING_PROGRAM = `import { definePracticeScript } from "@hephaestus/practice-scripts";
export default definePracticeScript({
    meta: {},
    async run(ctx) { return ctx.review({ facts: { commitSubject: "Add authentication" } }); },
});
`;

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

const remark = "I found no check elsewhere.";
const introduced = {
	summary: "The call skips authentication",
	explanation: "The added line calls insecure().",
	nextStep: "Call checked() here.",
	severity: "MAJOR",
	citations: [
		{
			sourcePath: "work/change/diff.patch",
			path: "src/Auth.java",
			startLine: 5,
			quote: "+ insecure();",
		},
	],
	basis: { type: "introduced", head: 0, explanation: "The change adds the call." },
};
const clean = {
	outcome: "NOT_MET",
	summary: introduced.summary,
	explanation: introduced.explanation,
	citations: [],
	evidence: {},
	problems: [introduced],
};
const revised = { ...clean, explanation: `${clean.explanation} ${remark}` };
function absenceCorrection(slug: string, followUp: SessionScript["followUp"], last?: typeof clean) {
	citing.push({
		slug,
		session: {
			submits: [
				{ ...clean, explanation: "I found no guard elsewhere." },
				revised,
				...(last === undefined ? [] : [last]),
			],
			checkRefusals: [{ reason: "absence_not_searched", message: remark }],
			followUp,
		},
	});
	return { slug, twice: followUp === true, expected: last ?? revised };
}
const corrected = absenceCorrection("kept-problem", true, clean);
const refusedAgain = absenceCorrection("still-unsupported", true, {
	...revised,
	explanation: "I found no other guard.",
});
const failedCheck = absenceCorrection("failed-check", "failed");
const noGrant = absenceCorrection("no-grant", false);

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

const TEAM = "team.work.elements";
const TEAM_TEXT = "evidence/snapshot/main.txt";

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

function teamCitation(startLine: number, endLine: number, quote: string) {
	return {
		sourceKind: TEAM,
		sourcePath: TEAM_TEXT,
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
	.parse(
		JSON.parse(
			readFileSync(new URL("live-met-on-incomplete-capture.json", import.meta.url), "utf8"),
		),
	);

/** A citation as the session cites it in this workspace: the live range, or only its first line. */
function staged(citation: Record<string, unknown>, firstLine = false) {
	const startLine = Number(citation.startLine);
	const endLine = firstLine ? startLine : Number(citation.endLine);
	return teamCitation(startLine, endLine, LIVE_LINES.slice(startLine - 1, endLine).join("\n"));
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

const UNDETERMINED = {
	outcome: "COULD_NOT_DETERMINE",
	summary: "The capture does not show whether every interactive element has a text label",
	explanation:
		"The Button carries the visible label Borrow, but the capture left hidden layers, images and prototypes out.",
	citations: [teamCitation(8, 8, "Button")],
	evidence: {
		openQuestions: [
			{
				openQuestion:
					"Does a hidden layer, image or prototype hold a control without a text label?",
				wouldSettleIt: "A capture of the design that leaves nothing out",
			},
		],
	},
};

const INCOMPLETE_CAPTURE = [
	{
		reason: "met_on_incomplete_capture",
		message:
			'The Met says "every" in "The design labels every interactive element with visible text", which speaks for all of what it judges or says something is absent, but its capture is incomplete: team.work.elements left out HIDDEN, IMAGE, PROTOTYPE. Claim only what the cited elements show, or answer Could not determine',
	},
];

/** A Met that the correction bounds to the elements it cites. */
const BOUNDED = {
	outcome: "MET",
	summary: "The Borrow button carries the visible text label Borrow",
	explanation: "The Button on line 8 holds the text Borrow on line 9.",
	citations: [teamCitation(8, 8, "Button"), teamCitation(9, 9, "Borrow")],
	evidence: {},
};

const teamPractices: StagedPractice[] = [];
/** Adds a practice whose session reads the whole snapshot, which a MET needs, and then submits these results. */
function teamReview(
	submits: unknown[],
	check: Pick<SessionScript, "checkFailures" | "checkRefusals"> = {},
) {
	const slug = `team-${teamPractices.length}`;
	teamPractices.push({
		slug,
		readsSources: [TEAM],
		itemKind: "team.board",
		session: { submits, bash: `cat ${TEAM_TEXT}`, ...check },
	});
	return slug;
}

const ACROSS_ELEMENTS = teamReview([labelled([teamCitation(8, 9, "Button\nBorrow")])]);
const LIVE_METS = Object.keys(live.candidates).map((reviewId) => ({
	reviewId,
	slug: teamReview([liveCandidate(reviewId), UNDETERMINED], { checkRefusals: INCOMPLETE_CAPTURE }),
}));
const FIRST_LINES = liveCandidate("74c6214f-2abd-4931-86d2-8fe9dbf95708", true);
const STILL_UNIVERSAL = {
	...FIRST_LINES,
	summary: "Each interactive element of the design carries a visible text label",
};
const REFUSED_TWICE = teamReview([FIRST_LINES, STILL_UNIVERSAL], {
	checkRefusals: INCOMPLETE_CAPTURE,
});
const UNANCHORED = teamReview([labelled([teamCitation(7, 7, "Lunch box outline")]), BOUNDED], {
	checkRefusals: [
		{
			reason: "citation_element_unresolved",
			message: "The cited lines context/snapshot/main.txt:7-7 are not within exactly one element",
		},
	],
});
const UNFOUND_QUOTE = teamReview([labelled(BOUNDED.citations), BOUNDED], {
	checkRefusals: [
		{
			reason: "duty_quote_unverified",
			message: "problems.1.basis.criterionQuote is absent from the pinned criteria and questions",
		},
	],
});
const ADMITTED = teamReview([labelled(BOUNDED.citations)]);
const LIVE_MET = liveCandidate("e79c4683-c91d-45d3-8cd6-382e9c4664d6");
const BOUNDED_AFTER = teamReview([LIVE_MET, BOUNDED], { checkRefusals: INCOMPLETE_CAPTURE });
const SILENT_AFTER = teamReview([LIVE_MET], { checkRefusals: INCOMPLETE_CAPTURE });
const SENT_AGAIN = teamReview([LIVE_MET, LIVE_MET], { checkRefusals: INCOMPLETE_CAPTURE });
const CHECK_LOST_ONCE = teamReview([LIVE_MET, UNDETERMINED], {
	checkRefusals: INCOMPLETE_CAPTURE,
	checkFailures: 1,
});
// Both passes lose their check twice.
const CHECK_LOST_TWICE = teamReview([BOUNDED], {
	checkRefusals: INCOMPLETE_CAPTURE,
	checkFailures: 4,
});
/** Without its search, a claim must go as a whole: another named source would keep it. */
const WITHOUT_THE_SEARCH =
	/remove what only it could show, whatever source you name\. Keep the outcome only if the cited lines carry it; otherwise submit COULD_NOT_DETERMINE\./u;
const LACKS_A_HANDLER = "The result says the checkout lacks a handler";
const ABSENCES = [
	{
		reason: "consulted_source_unread",
		message: LACKS_A_HANDLER,
		asks: [
			/Call the grep tool, not grep in bash, on the root of the checkout/u,
			WITHOUT_THE_SEARCH,
		],
	},
	{
		reason: "absence_not_searched",
		message:
			'The result says the repository lacks something beyond its citations, but no search of the whole checkout names what it says is absent: "No design record exists in the repository". The search "charts/base|design record" does not count, because it holds a slash and a space',
		asks: [
			// The refusal names the search that did not count, and the correction asks for one that does.
			/"charts\/base\|design record" does not count, because it holds a slash and a space\. .*Search again with single words/u,
			/names a whole category, do not search again: reword it/u,
			// The shared vectors hold this sentence, so the runner and admission judge it as a claim that needs its search.
			/"no file in the repository contains the words persisted, contract or auth"/u,
			WITHOUT_THE_SEARCH,
		],
	},
	{
		reason: "absence_hits_unexplained",
		message: LACKS_A_HANDLER,
		asks: [/Say in the result what the matches of the search are/u],
	},
	{
		reason: "absence_unbounded",
		message: LACKS_A_HANDLER,
		asks: [/name that content as the limit in evidence\.search\.boundary/u],
	},
].map((absence) => ({
	...absence,
	slug: teamReview([BOUNDED, { ...BOUNDED, explanation: "The Button reads Borrow." }], {
		checkRefusals: [{ reason: absence.reason, message: absence.message }],
	}),
}));

const team = newWorkspace("pi-team-citation-");
stagePractices(team, teamPractices);
writeIn(team, TEAM_TEXT, `${LIVE_DESIGN_SNAPSHOT}\n`);
writeIn(
	team,
	"evidence/manifest.json",
	JSON.stringify({
		files: [{ kind: TEAM, file: { path: TEAM_TEXT } }],
		sources: [
			{
				kind: TEAM,
				state: { availability: "AVAILABLE", completeness: "COMPLETE" },
				citation: { side: "FORBIDDEN", commit: "FORBIDDEN" },
			},
		],
		citableTexts: [
			{
				source: TEAM,
				path: "context/snapshot/main.txt",
				side: "NEW",
				commit: null,
				stagedPath: TEAM_TEXT,
				sha256: sha256(`${LIVE_DESIGN_SNAPSHOT}\n`),
			},
		],
	}),
);
const teamExit = await runRunner(team, {});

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

/** The corrections of a practice whose two passes send the same results: each pass gets its own. */
const inEachPass = (codes: string[]) => [codes, codes];

function teamOutcome(slug: string) {
	assert.equal(teamExit.status, 0, teamExit.stderr);
	return {
		...outcomeIn(team, slug),
		// The second pass over a team's work sends the same results again, so the first one shows the checks of a session.
		checks: capturedLines(team, "checked").filter((check) => {
			const results = field(field(check, "body"), "results");
			return (
				field(check, "pass") === 1 &&
				Array.isArray(results) &&
				field(results[0], "practiceSlug") === slug
			);
		}),
		corrections: field(field(readJsonFile(team, "out/runner-debug.json"), "corrections"), slug),
	};
}

void test("a team citation across elements is kept for admission to judge", () => {
	// Admission decides where an element ends; the runner does not refuse a range before it asks.
	const kept = teamOutcome(ACROSS_ELEMENTS);

	assert.doesNotMatch(kept.said, /spans several lines/u);
	assert.equal(kept.checks.length, 1);
	assert.partialDeepStrictEqual(kept.results, [
		{ candidate: { citations: [{ startLine: 8, endLine: 9 }] } },
	]);
});

for (const { reviewId, slug } of LIVE_METS) {
	void test(`the live Met ${reviewId.slice(0, 8)} on an incomplete capture ends Could not determine after its one correction`, () => {
		const ended = teamOutcome(slug);

		assert.match(ended.said, /admission would withhold this result — `met_on_incomplete_capture`/u);
		assert.match(ended.said, /left out HIDDEN, IMAGE, PROTOTYPE\./u);
		assert.match(ended.said, /Either keep the outcome, remove the words that speak for the whole/u);
		assert.match(
			ended.said,
			/COULD_NOT_DETERMINE, with an open question that names the left-out kinds as a limit of this review/u,
		);
		assert.equal(ended.checks.length, 1, "admission checks the practice once");
		assert.partialDeepStrictEqual(ended.checks, [
			{ body: { results: [{ candidate: { outcome: "MET" } }] } },
		]);
		assert.deepEqual(ended.corrections, inEachPass(["met_on_incomplete_capture"]));
		assert.partialDeepStrictEqual(ended.results, [
			{ candidate: { outcome: "COULD_NOT_DETERMINE" } },
		]);
	});
}

void test("only an absence correction gets another check, so staging decides on a corrected Met for incomplete capture", () => {
	const ended = teamOutcome(REFUSED_TWICE);

	assert.equal(ended.checks.length, 1, "a pass has one correction");
	assert.match(
		ended.said,
		new RegExp(
			`refused — admission would withhold this result[^]*${REFUSED_TWICE}: revised\\.`,
			"u",
		),
	);
	// Staging admits or withholds what the session kept; the server withholds this Met as met_on_incomplete_capture.
	assert.partialDeepStrictEqual(ended.results, [
		{ candidate: { outcome: "MET", summary: STILL_UNIVERSAL.summary } },
	]);
});

void test("a citation that admission cannot anchor on one element is corrected once and kept", () => {
	const ended = teamOutcome(UNANCHORED);

	assert.match(
		ended.said,
		/`citation_element_unresolved`: The cited lines context\/snapshot\/main\.txt:7-7/u,
	);
	assert.match(ended.said, /Cite within one element, in every citation that the refusal names/u);
	assert.equal(ended.checks.length, 1);
	assert.deepEqual(ended.corrections, inEachPass(["citation_element_unresolved"]));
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

void test("a criteria quote that admission cannot find is corrected once, with the words to quote", () => {
	const ended = teamOutcome(UNFOUND_QUOTE);

	assert.match(ended.said, /`duty_quote_unverified`: problems\.1\.basis\.criterionQuote/u);
	assert.match(ended.said, /exact words of the practice's criteria/u);
	assert.equal(ended.checks.length, 1, "a pass has one correction");
	assert.deepEqual(ended.corrections, inEachPass(["duty_quote_unverified"]));
});

void test("a result that admission would admit is kept at once", () => {
	const ended = teamOutcome(ADMITTED);

	assert.equal(ended.checks.length, 1);
	assert.doesNotMatch(ended.said, /admission would withhold/u);
	assert.equal(ended.corrections, undefined);
	assert.equal(ended.results.length, 1, ended.said);
});

void test("a Met that the correction bounds to its cited elements is kept", () => {
	const ended = teamOutcome(BOUNDED_AFTER);

	assert.deepEqual(ended.corrections, inEachPass(["met_on_incomplete_capture"]));
	assert.partialDeepStrictEqual(ended.results, [
		{ candidate: { outcome: "MET", summary: BOUNDED.summary } },
	]);
});

void test("a session that sends nothing after its correction is staged with the checked result", () => {
	const ended = teamOutcome(SILENT_AFTER);

	assert.equal(ended.checks.length, 1);
	// Staging records admission's refusal of this Met; the practice is no runtime non-result.
	assert.partialDeepStrictEqual(ended.results, [
		{ candidate: { outcome: "MET", summary: LIVE_MET.summary } },
	]);
});

void test("the same result sent again after its correction reaches staging", () => {
	const ended = teamOutcome(SENT_AGAIN);

	assert.doesNotMatch(ended.said, /identical to a result this turn already refused/u);
	assert.doesNotMatch(ended.said, /were refused; no more are accepted/u);
	assert.equal(ended.checks.length, 1);
	assert.partialDeepStrictEqual(ended.results, [
		{ candidate: { outcome: "MET", summary: LIVE_MET.summary } },
	]);
});

void test("a check whose answer is lost is sent once more and keeps its correction", () => {
	const ended = teamOutcome(CHECK_LOST_ONCE);

	assert.equal(ended.checks.length, 2, "the runner sends the same check once more");
	assert.deepEqual(ended.checks[0], ended.checks[1]);
	assert.match(ended.said, /admission would withhold this result — `met_on_incomplete_capture`/u);
	assert.deepEqual(ended.corrections, inEachPass(["met_on_incomplete_capture"]));
	assert.partialDeepStrictEqual(ended.results, [{ candidate: { outcome: "COULD_NOT_DETERMINE" } }]);
});

void test("a check that gets no answer twice leaves the result to staging", () => {
	const ended = teamOutcome(CHECK_LOST_TWICE);

	assert.equal(ended.checks.length, 2);
	assert.doesNotMatch(ended.said, /admission would withhold/u);
	assert.equal(ended.corrections, undefined);
	assert.partialDeepStrictEqual(ended.results, [{ candidate: { outcome: "MET" } }]);
});

for (const { reason, asks, message, slug } of ABSENCES) {
	void test(`an absence refused as ${reason} gets its own correction`, () => {
		const ended = teamOutcome(slug);

		assert.ok(ended.said.includes(`\`${reason}\`: ${message}`), ended.said);
		for (const ask of asks) {
			assert.match(ended.said, ask);
		}
		assert.deepEqual(ended.corrections, inEachPass([reason]));
	});
}

for (const { slug, twice, expected } of [corrected, refusedAgain, failedCheck, noGrant]) {
	void test(`an absence correction checks the revision once: ${slug}`, () => {
		const { said, results } = outcomeOf(slug);
		const checks = capturedLines(cwd, "checked").filter((check) => {
			const entries = field(field(check, "body"), "results");
			return Array.isArray(entries) && field(entries[0], "practiceSlug") === slug;
		});
		assert.equal(checks.length, 2, said);
		assert.deepEqual(
			checks.map((check) => field(check, "followUp")),
			[false, true],
		);
		const codes = ["absence_not_searched"];
		assert.deepEqual(
			field(field(readJsonFile(cwd, "out/runner-debug.json"), "corrections"), slug),
			twice ? [codes, codes] : [codes],
		);
		assert.doesNotMatch(said, /This is the one correction/u);
		if (twice) {
			assert.ok(said.includes(remark));
			assert.match(said, /same problem with the same cited lines and the same next step/u);
			assert.match(said, /including in evidence.search.*COULD_NOT_DETERMINE/u);
		} else {
			assert.doesNotMatch(said, /last correction/u);
		}
		// Staging still decides whether to withhold the submitted result when the claim remains.
		assert.partialDeepStrictEqual(results, [
			{
				candidate: {
					outcome: "NOT_MET",
					explanation: expected.explanation,
					problems: [
						{
							summary: introduced.summary,
							nextStep: introduced.nextStep,
							citations: [{ startLine: 10 }],
						},
					],
				},
			},
		]);
	});
}
