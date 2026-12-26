import assert from "node:assert/strict";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import nodePath from "node:path";
import { after, test } from "node:test";

import {
	capturedLines,
	field,
	readJsonFile,
	runRunner,
	SESSION_CANDIDATE,
	type StagedPractice,
	stagePractices,
} from "./program-host-runner.ts";

const citation = { path: "evidence/metadata.json", startLine: 1, quote: "Add login" };
const problem = {
	severity: "MAJOR",
	summary: "Authentication call is insecure",
	explanation: "The description names the insecure call.",
	citations: [citation],
	basis: {
		type: "duty",
		event: 0,
		criterionQuote: "Added authentication calls use checked(), not insecure().",
		explanation: "The event adds authentication.",
	},
};
const negative = { ...SESSION_CANDIDATE, citations: [], problems: [problem], evidence: {} };
/** Its quote says "must use" where the criteria say "use". */
const inexact = {
	...problem,
	summary: "Second authentication call is insecure",
	basis: {
		...problem.basis,
		criterionQuote: "Added authentication calls must use checked(), not insecure().",
	},
};
const uncertain = {
	outcome: "COULD_NOT_DETERMINE",
	summary: "Authentication check remains unclear",
	explanation: "The description does not settle whether the call is checked.",
	citations: [citation],
	evidence: {
		search: {
			consulted: ["scm.pull-request.diff"],
			lookedFor: "checked authentication call",
			boundary: "Captured change only",
		},
		openQuestions: [
			{
				openQuestion: "Is the call checked?",
				wouldSettleIt: "The implementation of the named authentication call.",
			},
		],
	},
};
const inapplicable = {
	...uncertain,
	outcome: "DOES_NOT_APPLY",
	summary: "No interface changes are described",
	evidence: {
		inapplicability: {
			consulted: ["scm.pull-request.core", "scm.pull-request.diff"],
			prerequisite: "UI changes",
			ruledOutBy: "The description names a server call.",
		},
	},
};

/** What the runner stores as it was sent. */
const FIRST_TRY = [
	...[null, [], "", {}].map(
		(empty) =>
			[
				`unused MET evidence ${JSON.stringify(empty)}`,
				{
					...uncertain,
					outcome: "met",
					evidence: { inapplicability: empty, openQuestions: empty },
				},
			] as const,
	),
	["lowercase negative outcome", { ...negative, outcome: "not_met" }],
	["mixed-case uncertain outcome", { ...uncertain, outcome: "Could_Not_Determine" }],
	["undetermined alias", { ...uncertain, outcome: "UNDETERMINED" }],
	["not applicable alias", { ...inapplicable, outcome: "not_applicable" }],
	...[null, [], "", {}].flatMap((empty) => [
		[
			`unused negative evidence ${JSON.stringify(empty)}`,
			{ ...negative, evidence: { inapplicability: empty } },
		] as const,
		[
			`unused inapplicable evidence ${JSON.stringify(empty)}`,
			{
				...inapplicable,
				evidence: { ...inapplicable.evidence, search: empty, openQuestions: empty },
			},
		] as const,
	]),
	["omitted problems", uncertain],
	["null problems", { ...uncertain, problems: null }],
	["empty problems", { ...uncertain, problems: [] }],
	["inapplicable null problems", { ...inapplicable, problems: null }],
	...[null, [], "", {}].map(
		(empty) =>
			[
				`unused uncertain result fields ${JSON.stringify(empty)}`,
				{ ...uncertain, problems: empty, example: empty },
			] as const,
	),
	...["args", "arguments", "input"].map(
		(wrapper) => [`one ${wrapper} wrapper`, { [wrapper]: negative }] as const,
	),
] as const;

const without = (value: Record<string, unknown>, key: string) =>
	Object.fromEntries(Object.entries(value).filter(([name]) => name !== key));
/** What the runner refuses with a correction example, and the corrected call that it then stores. */
const CORRECTED = [
	...[null, [], "", {}].flatMap((empty) => [
		[
			`empty inapplicability ${JSON.stringify(empty)}`,
			{ ...inapplicable, evidence: { inapplicability: empty } },
			inapplicable,
			/Required: inapplicability.*Corrected call example/iu,
		] as const,
		[
			`empty questions ${JSON.stringify(empty)}`,
			{ ...uncertain, evidence: { openQuestions: empty } },
			uncertain,
			/Required: openQuestions.*Corrected call example/iu,
		] as const,
	]),
	[
		"missing inapplicability",
		{ ...inapplicable, evidence: {} },
		inapplicable,
		/Required: inapplicability.*Corrected call example/iu,
	],
	[
		"missing open questions",
		{ ...uncertain, evidence: {} },
		uncertain,
		/Required: openQuestions.*Corrected call example/iu,
	],
	[
		"ambiguous PASS outcome",
		{ ...negative, outcome: "PASS" },
		negative,
		/outcome.*expected.*no outcome was inferred/iu,
	],
	[
		"ambiguous FAIL outcome",
		{ ...negative, outcome: "FAIL" },
		negative,
		/outcome.*expected.*no outcome was inferred/iu,
	],
	[
		"nonempty unused evidence",
		{ ...negative, evidence: inapplicable.evidence },
		negative,
		/evidence.inapplicability.*only search, openQuestions/iu,
	],
	[
		"string evidence",
		{ ...uncertain, evidence: "The description leaves this unclear." },
		uncertain,
		/evidence.*expected an evidence object.*COULD_NOT_DETERMINE.*openQuestions/iu,
	],
	[
		"invented evidence fields",
		{
			...uncertain,
			evidence: {
				consulted: ["scm.pull-request.core"],
				lookedFor: "checked call",
				boundary: "Captured description only",
			},
		},
		uncertain,
		/evidence.consulted.*only search, openQuestions[\s\S]*Captured description only/iu,
	],
	[
		"missing duty event",
		{ ...negative, problems: [{ ...problem, basis: without(problem.basis, "event") }] },
		negative,
		/problems\.0\.basis\.event.*expected.*integer/iu,
	],
	[
		"unknown basis field",
		{ ...negative, problems: [{ ...problem, basis: { ...problem.basis, observed: true } }] },
		negative,
		/problems\.0\.basis.*observed.*only/iu,
	],
	[
		"missing quote",
		{ ...negative, problems: [{ ...problem, citations: [without(citation, "quote")] }] },
		negative,
		/problems\.0\.citations\.0\.quote.*expected.*string/iu,
	],
	[
		"missing explanation",
		{ ...negative, problems: [without(problem, "explanation")] },
		negative,
		/problems\.0\.explanation.*expected.*string/iu,
	],
	["missing outcome", without(negative, "outcome"), negative, /outcome.*expected/iu],
	["null negative problems", { ...negative, problems: null }, negative, /problem/iu],
	["empty negative problems", { ...negative, problems: [] }, negative, /problem/iu],
	[
		"unsupported state basis",
		{
			...negative,
			problems: [{ ...problem, basis: { type: "state", explanation: "It is present." } }],
		},
		negative,
		/state_basis_not_allowed/iu,
	],
	[
		"a criteria quote that differs by one word",
		{ ...negative, problems: [problem, inexact] },
		{ ...negative, problems: [problem, { ...inexact, basis: problem.basis }] },
		/duty_quote_unverified: problems\.1\.basis\.criterionQuote: .*exact words/iu,
	],
	[
		"wrong record quote",
		{
			...negative,
			problems: [
				{ ...problem, citations: [{ ...citation, quote: "This text was never captured" }] },
			],
		},
		negative,
		/citation does not match/iu,
	],
	[
		"wrong record span",
		{
			...negative,
			problems: [
				{
					...problem,
					citations: [{ ...citation, startLine: 1, endLine: 2, quote: "Add login\nnot captured" }],
				},
			],
		},
		negative,
		/citation does not match/iu,
	],
] as const;

const introduced = {
	...negative,
	problems: [
		{
			...problem,
			basis: { type: "introduced", head: 0, explanation: "The work adds the insecure call." },
		},
	],
};
const WORK_WITHOUT_A_CHANGE = ["team.board", "scm.issue", "chat.thread", "team.model"];

const inexactAttempt = (number: number) => ({
	...negative,
	summary: `Attempt ${number} names an insecure call`,
	problems: [inexact],
});

// The runner judges each practice alone, so one run holds every submission, each in a practice of its own.
const practices: StagedPractice[] = [
	...FIRST_TRY.map(([, sent], at) => ({ slug: `first-try-${at}`, session: { submits: [sent] } })),
	...CORRECTED.map(([, sent, corrected], at) => ({
		slug: `corrected-${at}`,
		session: { submits: [sent, corrected] },
	})),
	{
		slug: "issue-state",
		itemKind: "scm.issue",
		session: {
			submits: [
				{
					...negative,
					problems: [{ ...problem, basis: { type: "state", explanation: "It is present." } }],
				},
				{
					...negative,
					problems: [
						{
							...problem,
							basis: {
								type: "duty",
								criterionQuote: "Added authentication calls use checked()",
								event: 0,
								explanation: "The criteria require this.",
							},
						},
					],
				},
			],
		},
	},
	...WORK_WITHOUT_A_CHANGE.map((itemKind, at) => ({
		slug: `introduced-${at}`,
		itemKind,
		session: { submits: [introduced, negative] },
	})),
	{
		slug: "introduced-change",
		itemKind: "scm.pull_request",
		session: { submits: [introduced] },
	},
	{
		slug: "inexact-draft",
		session: {
			drafts: true,
			submits: [
				{
					...negative,
					problems: [
						{ ...problem, key: "exact" },
						{ ...inexact, key: "inexact" },
					],
				},
			],
		},
	},
	{
		slug: "inexact-limit",
		// The ninth submission is correct, and comes after the limit of eight refusals.
		session: { submits: [...[1, 2, 3, 4, 5, 6, 7, 8].map(inexactAttempt), negative] },
	},
];
const cwd = mkdtempSync(nodePath.join(tmpdir(), "pi-schema-replay-"));
after(() => rmSync(cwd, { recursive: true, force: true }));
stagePractices(cwd, practices);
const exit = await runRunner(cwd, {});

/** What the first session of a practice captured: the second pass over a team's work does the same again. */
const linesOf = (name: string, slug: string) =>
	capturedLines(cwd, name)
		.filter((entry) => field(entry, "slug") === slug && field(entry, "pass") !== 2)
		.map((entry) => JSON.stringify(field(entry, "reply")));

function storedResults(slug: string): unknown[] {
	assert.equal(exit.status, 0, exit.stderr);
	const results = field(readJsonFile(cwd, "out/result.json"), "results");
	assert.ok(Array.isArray(results), exit.stderr);
	return results.filter((result: unknown) => field(result, "practiceSlug") === slug);
}

/** The replies to a practice whose last submission the runner stored. */
function repliesOf(slug: string): string[] {
	assert.equal(storedResults(slug).length, 1, exit.stderr);
	return linesOf("submitted", slug);
}

for (const [at, [name]] of FIRST_TRY.entries()) {
	void test(`submit_result stores ${name} on the first try`, () => {
		const replies = repliesOf(`first-try-${at}`);
		assert.equal(replies.length, 1);
		assert.match(replies[0] ?? "", /stored/u);
	});
}

for (const [at, row] of CORRECTED.entries()) {
	const { 0: name, 3: error } = row;
	void test(`submit_result explains ${name}, then stores the corrected call`, () => {
		const replies = repliesOf(`corrected-${at}`);
		assert.equal(replies.length, 2);
		assert.match(replies[0] ?? "", error);
		assert.match(replies[0] ?? "", /Correct(?:ed|ion).*example/iu);
		assert.doesNotMatch(replies[0] ?? "", /; also:|schema is false/iu);
		assert.match(replies[1] ?? "", /stored/u);
	});
}

void test("submit_result explains a state basis on an issue, then stores the duty basis", () => {
	const replies = repliesOf("issue-state");
	assert.equal(replies.length, 2);
	assert.match(replies[0] ?? "", /state_basis_not_allowed.*duty/iu);
	assert.match(replies[1] ?? "", /stored/u);
});

for (const [at, kind] of WORK_WITHOUT_A_CHANGE.entries()) {
	void test(`submit_result explains an introduced basis on ${kind}, then stores the duty basis`, () => {
		const replies = repliesOf(`introduced-${at}`);
		assert.equal(replies.length, 2);
		assert.match(replies[0] ?? "", /basis_revision_unsupported.*duty/iu);
		assert.match(replies[1] ?? "", /stored/u);
	});
}

void test("submit_result stores an introduced basis on a pull request on the first try", () => {
	const replies = repliesOf("introduced-change");
	assert.equal(replies.length, 1);
	assert.match(replies[0] ?? "", /stored/u);
});

void test("upsert_problem refuses a criteria quote that differs by one word and keeps no draft", () => {
	assert.equal(linesOf("problem-drafts", "inexact-draft").length, 1, exit.stderr);
	const refused = linesOf("refused", "inexact-draft");
	assert.equal(refused.length, 1, exit.stderr);
	assert.match(
		refused[0] ?? "",
		/duty_quote_unverified: problems\.0\.basis\.criterionQuote: .*exact words/iu,
	);
});

void test("inexact criteria quotes spend the practice's refusals, and the last result is not stored", () => {
	const replies = linesOf("submitted", "inexact-limit");
	assert.equal(replies.length, 9, exit.stderr);
	for (const reply of replies.slice(0, 8)) {
		assert.match(reply, /duty_quote_unverified/u);
	}
	assert.match(replies[7] ?? "", /No longer accepted \(refusal limit\)/u);
	assert.match(replies[8] ?? "", /no more are accepted/u);
	assert.deepEqual(storedResults("inexact-limit"), []);
	const checked = new Set(
		capturedLines(cwd, "checked").flatMap((entry) => {
			const results = field(field(entry, "body"), "results");
			return Array.isArray(results)
				? results.map((result: unknown) => field(result, "practiceSlug"))
				: [];
		}),
	);
	assert.ok(checked.has("first-try-0"), "a stored result was checked");
	assert.ok(!checked.has("inexact-limit"), "no refused result reaches admission");
});
