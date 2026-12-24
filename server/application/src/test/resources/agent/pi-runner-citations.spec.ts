import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import {
	existsSync,
	mkdirSync,
	mkdtempSync,
	readFileSync,
	realpathSync,
	rmSync,
	writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import nodePath from "node:path";
import { test } from "node:test";

import { z } from "../../../../../../docker/agents/practice-scripts/lib/core/practice-script.ts";
import {
	capturedLines,
	toldTheModel,
	field,
	readJsonFile,
	runRunner,
	stagePractices,
} from "./program-host-runner.ts";

const HEAD = "a".repeat(40);
const TREE = "scm.repository.tree";
const CORE = "scm.pull-request.core";
const text = "class Auth {\n  insecure();\n}\n";

async function run(
	citation: Record<string, unknown>,
	absolute = false,
	extraTexts: { commit: string; content: string }[] = [],
	prepared = false,
	changed = false,
) {
	const cwd = realpathSync(mkdtempSync(nodePath.join(tmpdir(), "pi-citation-")));
	stagePractices(cwd, [
		{
			slug: "test-practice",
			...(prepared
				? {
						program: `import { definePracticeScript } from "@hephaestus/practice-scripts";
export default definePracticeScript({
    meta: {},
    async run(ctx) { return ctx.review({ facts: { commitSubject: "Add authentication" } }); },
});
`,
					}
				: {}),
		},
	]);
	const write = (path: string, content: string) => {
		mkdirSync(nodePath.dirname(nodePath.join(cwd, path)), { recursive: true });
		writeFileSync(nodePath.join(cwd, path), content);
	};
	write("repos/primary/.git/HEAD", HEAD);
	write("repos/primary/src/Auth.java", text);
	write("evidence/auth.txt", text);
	write("evidence/message.txt", text);
	write(
		"work/change/diff.patch",
		"diff --git a/src/Auth.java b/src/Auth.java\n--- a/src/Auth.java\n+++ b/src/Auth.java\n@@ -10,0 +10,1 @@\n[L10] + insecure();\ndiff --git a/src/Other.java b/src/Other.java\n--- a/src/Other.java\n+++ b/src/Other.java\n@@ -20,0 +20,1 @@\n[L20] + insecure();\n",
	);
	write(
		"evidence/commits.json",
		JSON.stringify([{ sha: HEAD, message: "Add authentication" }], null, 2),
	);
	const manifest = {
		files: [
			{ kind: CORE, file: { path: "evidence/metadata.json" } },
			{ kind: "scm.pull-request.diff", file: { path: "evidence/change.json" } },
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
				kind: "scm.pull-request.diff",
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
			{
				source: CORE,
				path: "thread/message",
				side: "NEW",
				commit: null,
				stagedPath: "evidence/message.txt",
				sha256: createHash("sha256").update(text).digest("hex"),
			},
			{
				source: TREE,
				path: "src/Auth.java",
				side: "NEW",
				commit: HEAD,
				stagedPath: "evidence/auth.txt",
				sha256: createHash("sha256").update(text).digest("hex"),
			},
			// The changed file's NEW text, as a change capture registers it.
			...(changed
				? [
						{
							source: "scm.pull-request.diff",
							path: "src/Auth.java",
							side: "NEW",
							commit: null,
							stagedPath: "evidence/auth.txt",
							sha256: createHash("sha256").update(text).digest("hex"),
						},
					]
				: []),
			...extraTexts.map(({ commit, content }) => {
				write(`evidence/auth-${commit}.txt`, content);
				return {
					source: TREE,
					path: "src/Auth.java",
					side: "NEW",
					commit,
					stagedPath: `evidence/auth-${commit}.txt`,
					sha256: createHash("sha256").update(content).digest("hex"),
				};
			}),
		],
	};
	write("evidence/manifest.json", JSON.stringify(manifest));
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
				citations: [
					{ ...citation, ...(absolute ? { path: nodePath.join(cwd, String(citation.path)) } : {}) },
				],
				basis: {
					type: "duty",
					event: 0,
					criterionQuote: "Added authentication calls use checked(), not insecure().",
					explanation: "The cited authentication call does not use checked().",
				},
			},
		],
	};
	try {
		const exit = await runRunner(cwd, {}, { PI_HOST_SESSION_CANDIDATE: JSON.stringify(candidate) });
		const results = existsSync(nodePath.join(cwd, "out/result.json"))
			? field(readJsonFile(cwd, "out/result.json"), "results")
			: [];
		const replies = capturedLines(cwd, "submitted");
		return {
			...exit,
			results,
			replies,
			said: toldTheModel(cwd),
		};
	} finally {
		rmSync(cwd, { recursive: true, force: true });
	}
}

for (const [name, citation, absolute] of [
	[
		"repository-relative file",
		{ path: "src/Auth.java", startLine: 2, quote: "insecure();" },
		false,
	],
	[
		"checkout path",
		{ path: "repos/primary/src/Auth.java", startLine: 2, quote: "insecure();" },
		false,
	],
	[
		"absolute sandbox path",
		{ path: "repos/primary/src/Auth.java", startLine: 2, quote: "insecure();" },
		true,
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
		false,
	],
	[
		"captured plaintext file",
		{ path: "evidence/auth.txt", startLine: 2, quote: "insecure();" },
		false,
	],
	["captured logical text", { path: "thread/message", startLine: 2, quote: "insecure();" }, false],
	[
		"captured plaintext record",
		{ path: "evidence/message.txt", startLine: 2, quote: "insecure();" },
		false,
	],
	["captured record", { path: "evidence/metadata.json", startLine: 1, quote: "Add login" }, false],
	[
		"record source with a short path",
		{
			sourcePath: "evidence/metadata.json",
			path: "metadata.json",
			startLine: 1,
			quote: "Add login",
		},
		false,
	],
	[
		"diff source and physical line",
		{
			sourcePath: "work/change/diff.patch",
			path: "src/Auth.java",
			startLine: 5,
			quote: "+ insecure();",
		},
		false,
	],
	[
		"diff view alone",
		{ path: "work/change/diff.patch", startLine: 5, quote: "+ insecure();" },
		false,
	],
] satisfies [string, Record<string, unknown>, boolean][]) {
	void test(`submit_result accepts the ${name} without internal source bookkeeping`, async () => {
		const result = await run(citation, absolute);
		assert.equal(result.status, 0, result.stderr);
		assert.ok(Array.isArray(result.results) && result.results.length === 1, result.stderr);
		assert.match(JSON.stringify(result.replies), /stored/u);
		const first: unknown = result.results[0];
		if (name.includes("file") || name.includes("checkout") || name.includes("absolute")) {
			assert.partialDeepStrictEqual(first, {
				candidate: {
					problems: [
						{
							citations: [
								{
									sourceKind: TREE,
									sourcePath: "repos/primary/.git/HEAD",
									path: "src/Auth.java",
									commit: HEAD,
									startLine: 2,
									endLine: 2,
									quote: "insecure();",
								},
							],
						},
					],
				},
			});
		}
	});
}

void test("the live Git-log-as-HEAD shape is refused with an exact captured commit citation", async () => {
	// The live call cited three lines of git log as .git/HEAD. Keep its shape, with synthetic text and SHA.
	const result = await run({
		sourceKind: TREE,
		sourcePath: ".git/HEAD",
		path: ".git/HEAD",
		commit: HEAD,
		startLine: 1,
		endLine: 3,
		quote: `commit ${HEAD}\n    Add authentication\n    Add checked helper`,
	});
	assert.match(result.said, /A Git log is not the content of \.git\/HEAD/u);
	assert.match(result.said, /Corrected citation example:/u);
	assert.match(result.said, /commits\.json/u);
	const example = /Corrected citation example: (?<example>\{[^\n]*?\})\./u.exec(result.said)?.groups
		?.example;
	assert.ok(example !== undefined, result.stderr);
	const corrected: unknown = JSON.parse(example);
	assert.ok(typeof corrected === "object" && corrected !== null);
	assert.deepEqual(corrected, { path: "evidence/commits.json", startLine: 3, quote: HEAD });
	const accepted = await run({ ...corrected });
	assert.equal(accepted.status, 0, accepted.stderr);
	assert.ok(Array.isArray(accepted.results) && accepted.results.length === 1, accepted.stderr);
});

void test("generated practice input redirects citations to captured evidence without admitting it", async () => {
	const result = await run(
		{
			path: "work/review-input/test-practice.json",
			startLine: 3,
			quote: '"commitSubject": "Add authentication"',
		},
		false,
		[],
		true,
	);
	assert.match(result.said, /generated practice preparation, not captured evidence/u);
	assert.match(result.said, /read\(\{"path":"evidence\/manifest\.json"\}\)/u);
	assert.doesNotMatch(result.said, /no such file at commit/u);
	assert.deepEqual(result.results, []);

	const captured = await run(
		{
			path: "evidence/commits.json",
			startLine: 4,
			quote: '"message": "Add authentication"',
		},
		false,
		[],
		true,
	);
	assert.equal(captured.status, 0, captured.stderr);
	assert.ok(Array.isArray(captured.results) && captured.results.length === 1, captured.stderr);
	assert.match(JSON.stringify(captured.replies), /stored/u);
});

void test("an absolute generated-input citation receives the same captured-source correction", async () => {
	const result = await run(
		{
			path: "work/review-input/test-practice.json",
			startLine: 3,
			quote: '"commitSubject": "Add authentication"',
		},
		true,
		[],
		true,
	);
	assert.match(result.said, /generated practice preparation, not captured evidence/u);
	assert.match(result.said, /read\(\{"path":"evidence\/manifest\.json"\}\)/u);
	assert.doesNotMatch(result.said, /no such file at commit/u);
	assert.deepEqual(result.results, []);
});

// The live shape: optional identities omitted, the changed file, its side, lines and quote supplied.
const CHANGED_LINE = {
	path: "src/Auth.java",
	side: "NEW",
	startLine: 10,
	endLine: 10,
	quote: "insecure();",
};

void test("a changed line cited with its side but no source is stored as a citation of the change", async () => {
	const result = await run(CHANGED_LINE, false, [], false, true);
	assert.equal(result.status, 0, result.stderr);
	assert.doesNotMatch(result.said, /side is forbidden/u);
	assert.partialDeepStrictEqual(result.results, [
		{
			candidate: {
				problems: [
					{
						citations: [
							{
								sourceKind: "scm.pull-request.diff",
								sourcePath: "evidence/change.json",
								path: "src/Auth.java",
								side: "NEW",
								startLine: 10,
								endLine: 10,
							},
						],
					},
				],
			},
		},
	]);
});

function storedCitation(result: Awaited<ReturnType<typeof run>>): unknown {
	assert.equal(result.status, 0, result.stderr);
	assert.ok(Array.isArray(result.results) && result.results.length === 1, result.said);
	const problems = field(field(result.results[0], "candidate"), "problems");
	assert.ok(Array.isArray(problems) && problems.length === 1);
	const citations = field(problems[0], "citations");
	assert.ok(Array.isArray(citations) && citations.length === 1);
	return citations[0];
}

void test("a side alone never makes a citation one of the change", async () => {
	const uncaptured = await run(CHANGED_LINE);
	const repository = await run({ ...CHANGED_LINE, sourceKind: TREE }, false, [], false, true);
	for (const result of [uncaptured, repository]) {
		assert.deepEqual(storedCitation(result), {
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

void test("a quote that is not the changed line is refused with a line of the change to cite", async () => {
	const result = await run({ ...CHANGED_LINE, quote: "checked(token);" }, false, [], false, true);
	assert.match(result.said, /citation does not match src\/Auth\.java:10-10 \(NEW\)/u);
	assert.match(
		result.said,
		/Corrected citation example: .*"sourceKind":"scm\.pull-request\.diff"/u,
	);
	assert.deepEqual(result.results, []);
});

void test("a commit that the checkout does not hold says nothing about the file", async () => {
	const result = await run(
		{ path: "src/Missing.java", startLine: 1, quote: "missing();" },
		false,
		[],
		true,
	);
	assert.match(result.said, /citation does not match src\/Missing\.java/u);
	assert.match(result.said, /could not be read at commit/u);
	assert.doesNotMatch(result.said, /generated practice preparation/u);
	assert.deepEqual(result.results, []);
});

void test("a wrong repository quotation is refused and its corrected citation verifies", async () => {
	const result = await run({ path: "src/Auth.java", startLine: 2, quote: "insecure(user);" });
	assert.match(result.said, /reads .*insecure/u);
	const example = /Corrected citation example: (?<example>\{[^\n]*?\})\./u.exec(result.said)?.groups
		?.example;
	assert.ok(example !== undefined, result.stderr);
	const corrected: unknown = JSON.parse(example);
	assert.ok(typeof corrected === "object" && corrected !== null);
	const accepted = await run({ ...corrected });
	assert.equal(accepted.status, 0, accepted.stderr);
	assert.ok(Array.isArray(accepted.results) && accepted.results.length === 1, accepted.stderr);
});

void test("a repeated diff quote resolves the physical line's file instead of choosing another occurrence", async () => {
	const result = await run({
		path: "work/change/diff.patch",
		startLine: 10,
		quote: "+ insecure();",
	});
	assert.equal(result.status, 0, result.stderr);
	assert.ok(Array.isArray(result.results) && result.results.length === 1, result.stderr);
	assert.partialDeepStrictEqual(result.results[0], {
		candidate: {
			problems: [
				{
					citations: [
						{
							sourceKind: "scm.pull-request.diff",
							sourcePath: "evidence/change.json",
							path: "src/Other.java",
							side: "NEW",
							startLine: 20,
							endLine: 20,
							quote: " insecure();",
						},
					],
				},
			],
		},
	});
});

void test("an absolute path outside the sandbox cannot provide evidence", async () => {
	const result = await run({ path: "/etc/passwd", startLine: 1, quote: "root" });
	assert.match(result.said, /outside the captured sandbox/u);
	assert.deepEqual(result.results, []);
});

for (const citation of [
	{ path: "src/Auth.java", startLine: 2, quote: "insecure();", side: "OLD" },
	{ path: "thread/message", startLine: 2, quote: "insecure();", side: "OLD" },
	{ path: "evidence/metadata.json", startLine: 1, quote: "Add login", commit: HEAD },
]) {
	void test(`a prohibited citation field on ${citation.path} is dropped with a note`, async () => {
		const result = await run(citation);
		const dropped = citation.side === undefined ? "commit" : "side";
		assert.ok(result.said.includes(`dropped ${dropped} from ${citation.path}`), result.said);
		const stored = storedCitation(result);
		assert.equal(field(stored, dropped), undefined);
		assert.equal(field(stored, "path"), citation.path);
		assert.equal(field(stored, "quote"), citation.quote);
	});

	void test(`dropping a prohibited field on ${citation.path} still refuses a false quote`, async () => {
		const result = await run({ ...citation, quote: "checked(token);" });
		assert.match(result.said, /citation does not match/u);
		assert.deepEqual(result.results, []);
	});
}

void test("a forbidden commit cannot hide a captured thread message", async () => {
	const message = {
		path: "thread/message",
		startLine: 2,
		quote: "insecure();",
		side: "OLD",
		commit: HEAD,
	};
	const result = await run(message);
	assert.match(result.said, /dropped side from thread\/message/u);
	assert.match(result.said, /dropped commit from thread\/message/u);
	assert.deepEqual(storedCitation(result), {
		sourceKind: CORE,
		sourcePath: "evidence/metadata.json",
		path: "thread/message",
		startLine: 2,
		endLine: 2,
		quote: "insecure();",
	});

	const repository = await run({ ...message, sourceKind: TREE });
	assert.match(
		repository.said,
		/citation does not match thread\/message:2-2 .*repos\/primary\/\.git\/HEAD/u,
	);
	assert.deepEqual(repository.results, []);
});

void test("a file captured at several commits resolves an omitted commit to the reviewed head", async () => {
	const result = await run({ path: "src/Auth.java", startLine: 2, quote: "insecure();" }, false, [
		{ commit: "c".repeat(40), content: "class Auth {\n  legacy();\n}\n" },
	]);
	assert.equal(result.status, 0, result.stderr);
	assert.ok(Array.isArray(result.results) && result.results.length === 1, result.stderr);
	assert.match(JSON.stringify(result.replies), /stored/u);
});

void test("an explicit commit still selects an older captured version of the file", async () => {
	const older = "c".repeat(40);
	const result = await run(
		{ path: "src/Auth.java", startLine: 2, quote: "legacy();", commit: older },
		false,
		[{ commit: older, content: "class Auth {\n  legacy();\n}\n" }],
	);
	assert.equal(result.status, 0, result.stderr);
	assert.ok(Array.isArray(result.results) && result.results.length === 1, result.stderr);
});

// The snapshots of the live 12-07 preflight pair (synthetic boards): every line is one element, and the Button
// frame and its text "Borrow" are two elements on lines 8 and 9.
const TEAM = "team.work.elements";
const DESIGN_SNAPSHOT = [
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
].join("\n");

async function runTeam(
	snapshot: string,
	candidate: Record<string, unknown>,
	read = false,
	session: Record<string, string> = {},
) {
	const cwd = realpathSync(mkdtempSync(nodePath.join(tmpdir(), "pi-team-citation-")));
	stagePractices(cwd, [{ slug: "test-practice", readsSources: [TEAM], itemKind: "team.board" }]);
	mkdirSync(nodePath.join(cwd, "evidence/snapshot"), { recursive: true });
	writeFileSync(nodePath.join(cwd, "evidence/snapshot/main.txt"), `${snapshot}\n`);
	writeFileSync(
		nodePath.join(cwd, "evidence/manifest.json"),
		JSON.stringify({
			files: [{ kind: TEAM, file: { path: "evidence/snapshot/main.txt" } }],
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
					stagedPath: "evidence/snapshot/main.txt",
					sha256: createHash("sha256").update(`${snapshot}\n`).digest("hex"),
				},
			],
		}),
	);
	try {
		const exit = await runRunner(
			cwd,
			{},
			{
				PI_HOST_SESSION_CANDIDATE: JSON.stringify(candidate),
				// A MET result needs the session to have read the snapshot to its last line.
				...(read ? { PI_HOST_BASH_COMMAND: "cat evidence/snapshot/main.txt" } : {}),
				...session,
			},
		);
		const results = existsSync(nodePath.join(cwd, "out/result.json"))
			? field(readJsonFile(cwd, "out/result.json"), "results")
			: [];
		const debug = existsSync(nodePath.join(cwd, "out/runner-debug.json"))
			? readJsonFile(cwd, "out/runner-debug.json")
			: {};
		return {
			...exit,
			results,
			said: toldTheModel(cwd),
			checks: capturedLines(cwd, "checked"),
			corrections: field(debug, "corrections"),
		};
	} finally {
		rmSync(cwd, { recursive: true, force: true });
	}
}

function teamCitation(startLine: number, endLine: number, quote: string) {
	return {
		sourceKind: TEAM,
		sourcePath: "evidence/snapshot/main.txt",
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

void test("a team citation across elements is kept for admission to judge", async () => {
	// Admission decides where an element ends; the runner does not refuse a range before it asks.
	const kept = await runTeam(
		DESIGN_SNAPSHOT,
		labelled([teamCitation(8, 9, "Button\nBorrow")]),
		true,
	);

	assert.equal(kept.status, 0, kept.said);
	assert.doesNotMatch(kept.said, /spans several lines/u);
	assert.equal(kept.checks.length, 1);
	assert.partialDeepStrictEqual(kept.results, [
		{
			practiceSlug: "test-practice",
			candidate: { citations: [{ startLine: 8, endLine: 9 }] },
		},
	]);
});

// The b517a490e7 snapshot that the live Design reviews of drill-design-labels read (12-06 and 12-08).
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

const INCOMPLETE_CAPTURE = JSON.stringify([
	{
		reason: "met_on_incomplete_capture",
		message:
			'The Met says "every" in "The design labels every interactive element with visible text", which speaks for all of what it judges or says something is absent, but its capture is incomplete: team.work.elements left out HIDDEN, IMAGE, PROTOTYPE. Claim only what the cited elements show, or answer Could not determine',
	},
]);

/** A Met that the correction bounds to the elements it cites. */
const BOUNDED = {
	outcome: "MET",
	summary: "The Borrow button carries the visible text label Borrow",
	explanation: "The Button on line 8 holds the text Borrow on line 9.",
	citations: [teamCitation(8, 8, "Button"), teamCitation(9, 9, "Borrow")],
	evidence: {},
};

for (const reviewId of Object.keys(live.candidates)) {
	void test(`the live Met ${reviewId.slice(0, 8)} on an incomplete capture ends Could not determine after its one correction`, async () => {
		const ended = await runTeam(LIVE_DESIGN_SNAPSHOT, liveCandidate(reviewId), true, {
			PI_HOST_CHECK_REFUSALS: INCOMPLETE_CAPTURE,
			PI_HOST_SESSION_CORRECTION: JSON.stringify(UNDETERMINED),
		});

		assert.equal(ended.status, 0, ended.said);
		assert.match(ended.said, /admission would withhold this result — `met_on_incomplete_capture`/u);
		assert.match(ended.said, /left out HIDDEN, IMAGE, PROTOTYPE\./u);
		assert.match(ended.said, /Either keep the outcome, remove the words that speak for the whole/u);
		assert.match(
			ended.said,
			/COULD_NOT_DETERMINE, with an open question that names the left-out kinds as a limit of this review/u,
		);
		assert.equal(ended.checks.length, 1, "admission checks the practice once");
		assert.partialDeepStrictEqual(ended.checks, [
			{ body: { results: [{ practiceSlug: "test-practice", candidate: { outcome: "MET" } }] } },
		]);
		assert.deepEqual(ended.corrections, { "test-practice": ["met_on_incomplete_capture"] });
		assert.partialDeepStrictEqual(ended.results, [
			{ practiceSlug: "test-practice", candidate: { outcome: "COULD_NOT_DETERMINE" } },
		]);
	});
}

void test("a corrected result is not checked again, so a second refusal is left to staging", async () => {
	const stillUniversal = {
		...liveCandidate("74c6214f-2abd-4931-86d2-8fe9dbf95708", true),
		summary: "Each interactive element of the design carries a visible text label",
	};
	const ended = await runTeam(
		LIVE_DESIGN_SNAPSHOT,
		liveCandidate("74c6214f-2abd-4931-86d2-8fe9dbf95708", true),
		true,
		{
			PI_HOST_CHECK_REFUSALS: INCOMPLETE_CAPTURE,
			PI_HOST_SESSION_CORRECTION: JSON.stringify(stillUniversal),
		},
	);

	assert.equal(ended.status, 0, ended.said);
	assert.equal(ended.checks.length, 1, "a practice has one correction");
	assert.match(
		ended.said,
		/refused — admission would withhold this result[^]*test-practice: revised\./u,
	);
	// Staging admits or withholds what the session kept; the server withholds this Met as met_on_incomplete_capture.
	assert.partialDeepStrictEqual(ended.results, [
		{
			practiceSlug: "test-practice",
			candidate: { outcome: "MET", summary: stillUniversal.summary },
		},
	]);
});

void test("a citation that admission cannot anchor on one element is corrected once and kept", async () => {
	const ended = await runTeam(
		DESIGN_SNAPSHOT,
		labelled([teamCitation(7, 7, "Lunch box outline")]),
		true,
		{
			PI_HOST_CHECK_REFUSALS: JSON.stringify([
				{
					reason: "citation_element_unresolved",
					message:
						"The cited lines context/snapshot/main.txt:7-7 are not within exactly one element",
				},
			]),
			PI_HOST_SESSION_CORRECTION: JSON.stringify(
				labelled([teamCitation(8, 8, "Button"), teamCitation(9, 9, "Borrow")]),
			),
		},
	);

	assert.equal(ended.status, 0, ended.said);
	assert.match(
		ended.said,
		/`citation_element_unresolved`: The cited lines context\/snapshot\/main\.txt:7-7/u,
	);
	assert.match(ended.said, /Cite within one element, in every citation that the refusal names/u);
	assert.equal(ended.checks.length, 1);
	assert.deepEqual(ended.corrections, { "test-practice": ["citation_element_unresolved"] });
	assert.partialDeepStrictEqual(ended.results, [
		{
			practiceSlug: "test-practice",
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

void test("a criteria quote that admission cannot find is corrected once, with the words to quote", async () => {
	const ended = await runTeam(
		DESIGN_SNAPSHOT,
		labelled([teamCitation(8, 8, "Button"), teamCitation(9, 9, "Borrow")]),
		true,
		{
			PI_HOST_CHECK_REFUSALS: JSON.stringify([
				{
					reason: "duty_quote_unverified",
					message:
						"problems.1.basis.criterionQuote is absent from the pinned criteria and questions",
				},
			]),
			PI_HOST_SESSION_CORRECTION: JSON.stringify(BOUNDED),
		},
	);

	assert.equal(ended.status, 0, ended.said);
	assert.match(ended.said, /`duty_quote_unverified`: problems\.1\.basis\.criterionQuote/u);
	assert.match(ended.said, /exact words of the practice's criteria/u);
	assert.equal(ended.checks.length, 1, "a practice has one correction");
	assert.deepEqual(ended.corrections, { "test-practice": ["duty_quote_unverified"] });
});

void test("a result that admission would admit is kept at once", async () => {
	const ended = await runTeam(
		DESIGN_SNAPSHOT,
		labelled([teamCitation(8, 8, "Button"), teamCitation(9, 9, "Borrow")]),
		true,
	);

	assert.equal(ended.status, 0, ended.said);
	assert.equal(ended.checks.length, 1);
	assert.doesNotMatch(ended.said, /admission would withhold/u);
	assert.equal(ended.corrections, undefined);
	assert.ok(Array.isArray(ended.results) && ended.results.length === 1, ended.said);
});

void test("a Met that the correction bounds to its cited elements is kept", async () => {
	const ended = await runTeam(
		LIVE_DESIGN_SNAPSHOT,
		liveCandidate("e79c4683-c91d-45d3-8cd6-382e9c4664d6"),
		true,
		{
			PI_HOST_CHECK_REFUSALS: INCOMPLETE_CAPTURE,
			PI_HOST_SESSION_CORRECTION: JSON.stringify(BOUNDED),
		},
	);

	assert.equal(ended.status, 0, ended.said);
	assert.deepEqual(ended.corrections, { "test-practice": ["met_on_incomplete_capture"] });
	assert.partialDeepStrictEqual(ended.results, [
		{ practiceSlug: "test-practice", candidate: { outcome: "MET", summary: BOUNDED.summary } },
	]);
});

void test("a session that sends nothing after its correction is staged with the checked result", async () => {
	const met = liveCandidate("e79c4683-c91d-45d3-8cd6-382e9c4664d6");
	const ended = await runTeam(LIVE_DESIGN_SNAPSHOT, met, true, {
		PI_HOST_CHECK_REFUSALS: INCOMPLETE_CAPTURE,
	});

	assert.equal(ended.status, 0, ended.said);
	assert.equal(ended.checks.length, 1);
	// Staging records admission's refusal of this Met; the practice is no runtime non-result.
	assert.partialDeepStrictEqual(ended.results, [
		{ practiceSlug: "test-practice", candidate: { outcome: "MET", summary: met.summary } },
	]);
});

void test("the same result sent again after its correction reaches staging", async () => {
	const met = liveCandidate("e79c4683-c91d-45d3-8cd6-382e9c4664d6");
	const ended = await runTeam(LIVE_DESIGN_SNAPSHOT, met, true, {
		PI_HOST_CHECK_REFUSALS: INCOMPLETE_CAPTURE,
		PI_HOST_SESSION_CORRECTION: JSON.stringify(met),
	});

	assert.equal(ended.status, 0, ended.said);
	assert.doesNotMatch(ended.said, /identical to a result this turn already refused/u);
	assert.doesNotMatch(ended.said, /were refused; no more are accepted/u);
	assert.equal(ended.checks.length, 1);
	assert.partialDeepStrictEqual(ended.results, [
		{ practiceSlug: "test-practice", candidate: { outcome: "MET", summary: met.summary } },
	]);
});

void test("a check whose answer is lost is sent once more and keeps its correction", async () => {
	const ended = await runTeam(
		LIVE_DESIGN_SNAPSHOT,
		liveCandidate("e79c4683-c91d-45d3-8cd6-382e9c4664d6"),
		true,
		{
			PI_HOST_CHECK_REFUSALS: INCOMPLETE_CAPTURE,
			PI_HOST_CHECK_FAILURES: "1",
			PI_HOST_SESSION_CORRECTION: JSON.stringify(UNDETERMINED),
		},
	);

	assert.equal(ended.status, 0, ended.said);
	assert.equal(ended.checks.length, 2, "the runner sends the same check once more");
	assert.deepEqual(ended.checks[0], ended.checks[1]);
	assert.match(ended.said, /admission would withhold this result — `met_on_incomplete_capture`/u);
	assert.deepEqual(ended.corrections, { "test-practice": ["met_on_incomplete_capture"] });
	assert.partialDeepStrictEqual(ended.results, [
		{ practiceSlug: "test-practice", candidate: { outcome: "COULD_NOT_DETERMINE" } },
	]);
});

void test("a check that gets no answer twice leaves the result to staging", async () => {
	const ended = await runTeam(DESIGN_SNAPSHOT, BOUNDED, true, {
		PI_HOST_CHECK_REFUSALS: INCOMPLETE_CAPTURE,
		PI_HOST_CHECK_FAILURES: "2",
	});

	assert.equal(ended.status, 0, ended.said);
	assert.equal(ended.checks.length, 2);
	assert.doesNotMatch(ended.said, /admission would withhold/u);
	assert.equal(ended.corrections, undefined);
	assert.partialDeepStrictEqual(ended.results, [
		{ practiceSlug: "test-practice", candidate: { outcome: "MET" } },
	]);
});

for (const reason of ["consulted_source_unread", "absence_not_searched"]) {
	void test(`a correction for ${reason} leaves no way to keep what only a search shows`, async () => {
		const ended = await runTeam(DESIGN_SNAPSHOT, BOUNDED, true, {
			PI_HOST_CHECK_REFUSALS: JSON.stringify([
				{ reason, message: "The result says the checkout lacks a handler" },
			]),
			PI_HOST_SESSION_CORRECTION: JSON.stringify(UNDETERMINED),
		});

		assert.equal(ended.status, 0, ended.said);
		assert.match(
			ended.said,
			/remove what only it could show, whatever source you name\. Keep the outcome only if the cited lines carry it; otherwise submit COULD_NOT_DETERMINE\./u,
		);
	});
}

void test("the correction of a claim about a whole category asks for no other search", async () => {
	const ended = await runTeam(DESIGN_SNAPSHOT, BOUNDED, true, {
		PI_HOST_CHECK_REFUSALS: JSON.stringify([
			{
				reason: "absence_not_searched",
				message: "That names a whole category, and no search of words can show that one is absent",
			},
		]),
		PI_HOST_SESSION_CORRECTION: JSON.stringify(UNDETERMINED),
	});

	assert.equal(ended.status, 0, ended.said);
	assert.match(ended.said, /names a whole category, do not search again: reword it/u);
	// The shared vectors hold this sentence, so the runner and admission judge it as a claim that needs its search.
	assert.match(
		ended.said,
		/"no file in the repository contains the words persisted, contract or auth"/u,
	);
});

void test("the correction names the search that did not count and asks for single words", async () => {
	const message =
		'The result says the repository lacks something beyond its citations, but no search of the whole checkout names what it says is absent: "No design record exists in the repository". The search "charts/base|design record" does not count, because it holds a slash and a space';
	const ended = await runTeam(DESIGN_SNAPSHOT, BOUNDED, true, {
		PI_HOST_CHECK_REFUSALS: JSON.stringify([{ reason: "absence_not_searched", message }]),
		PI_HOST_SESSION_CORRECTION: JSON.stringify({
			...BOUNDED,
			explanation: "The Button reads Borrow.",
		}),
	});

	assert.equal(ended.status, 0, ended.said);
	assert.match(
		ended.said,
		/"charts\/base\|design record" does not count, because it holds a slash and a space\. .*single words/u,
	);
});

for (const [reason, ask] of [
	["consulted_source_unread", /Call the grep tool, not grep in bash, on the root of the checkout/u],
	["absence_not_searched", /Search again with single words/u],
	["absence_hits_unexplained", /Say in the result what the matches of the search are/u],
	["absence_unbounded", /name that content as the limit in evidence\.search\.boundary/u],
] as const) {
	void test(`an absence refused as ${reason} gets its own correction`, async () => {
		const ended = await runTeam(DESIGN_SNAPSHOT, BOUNDED, true, {
			PI_HOST_CHECK_REFUSALS: JSON.stringify([
				{ reason, message: "The result says the checkout lacks a handler" },
			]),
			PI_HOST_SESSION_CORRECTION: JSON.stringify({
				...BOUNDED,
				explanation: "The Button reads Borrow.",
			}),
		});

		assert.equal(ended.status, 0, ended.said);
		assert.match(
			ended.said,
			new RegExp(`\`${reason}\`: The result says the checkout lacks a handler`, "u"),
		);
		assert.match(ended.said, ask);
		assert.deepEqual(ended.corrections, { "test-practice": [reason] });
	});
}
