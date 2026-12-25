import assert from "node:assert/strict";
import { mkdtempSync, realpathSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import test from "node:test";

import { executionReportSchema } from "../../../../../../docker/agents/practice-scripts/lib/core/contract.ts";
import {
	capturedLines,
	field,
	readJsonFile,
	runRunner,
	stagedRequest,
	stagePractices,
} from "./program-host-runner.ts";

const QUESTIONS = [
	{ key: "names-change", text: "Does the title name the change?" },
	{ key: "names-target", text: "Does the record name a draft change?" },
	{ key: "names-risk", text: "Does the record name what the change can break?" },
];

const cite = (quote: string) => ({ path: "evidence/metadata.json", startLine: 1, quote });

/**
 * The scripted model's answers, one per call. The first cites a line that does not hold its quote, so the host
 * refuses it and asks once more. The second question's no ends the questions: the third is never asked.
 */
const ANSWERS = [
	{
		answer: "yes",
		summary: "The title names the change.",
		citations: [cite("Remove logout")],
		nextStep: null,
		prerequisite: null,
	},
	{
		answer: "yes",
		summary: "The title names the change as adding a login.",
		citations: [cite("Add login")],
		nextStep: null,
		prerequisite: null,
	},
	{
		answer: "no",
		summary: "The record marks the change as no draft.",
		citations: [cite('"is_draft":false')],
		nextStep: "Mark the change as a draft until it is ready.",
		prerequisite: null,
	},
];

const ANSWER_ONLY = {
	tools: ["answer_question"],
	toolChoice: { type: "function", function: { name: "answer_question" } },
};

/** One practice with questions, on the real SDK, against a model that answers from `answers`. */
async function reviewByQuestions(
	t: test.TestContext,
	answers: readonly object[] = ANSWERS,
	environment: Record<string, string> = {},
	readsSources?: string[],
	captured?: { kind: string; state: object },
) {
	const cwd = realpathSync(mkdtempSync(path.join(tmpdir(), "pi-question-sessions-")));
	t.after(() => rmSync(cwd, { recursive: true, force: true }));
	stagePractices(cwd, [{ slug: "test-practice", questions: QUESTIONS, readsSources }]);
	if (captured !== undefined) {
		const manifest = readJsonFile(cwd, "evidence/manifest.json");
		const sources = field(manifest, "sources");
		assert.ok(Array.isArray(sources));
		for (const source of sources.filter((entry) => field(entry, "kind") === captured.kind)) {
			Object.assign(source, { state: { availability: "AVAILABLE", ...captured.state } });
		}
		writeFileSync(path.join(cwd, "evidence/manifest.json"), JSON.stringify(manifest));
	}
	// The provider forces the tool that a session must call, as a deployment with forced tool choice does.
	writeFileSync(
		path.join(cwd, "pi-provider.json"),
		JSON.stringify({
			apiProtocol: "openai-completions",
			modelId: "test-model",
			forcedToolChoice: true,
		}),
	);
	const exit = await runRunner(
		cwd,
		{},
		{ PI_HOST_REAL_SDK: cwd, PI_HOST_ANSWERS: JSON.stringify(answers), ...environment },
	);
	return { cwd, exit };
}

void test("a practice with questions asks each in one forced answer call and stages the result they decide", async (t) => {
	const { cwd, exit } = await reviewByQuestions(t);

	const calls = capturedLines(cwd, "model-requests");
	assert.ok(calls.length > 0, exit.stderr);
	// Each call offers the answer tool alone and makes the model call it.
	for (const call of calls) {
		assert.deepEqual(
			{ tools: field(call, "tools"), toolChoice: field(call, "toolChoice") },
			ANSWER_ONLY,
			"a question session offers and forces the answer tool alone",
		);
	}
	assert.equal(exit.status, 0, exit.stderr);
	// The first question again after its one correction, then the second; its no ends the questions.
	assert.deepEqual(
		calls.map((call) => [field(call, "question"), field(call, "correction")]),
		[
			["1", false],
			["1", true],
			["2", false],
		],
		exit.stderr,
	);

	const staged = stagedRequest(cwd);
	const { results } = staged;
	assert.ok(Array.isArray(results) && results.length === 1, exit.stderr);
	const candidate = field(results[0], "candidate");
	assert.equal(field(candidate, "outcome"), "NOT_MET", exit.stderr);
	const problems = field(candidate, "problems");
	assert.ok(Array.isArray(problems) && problems.length === 1, exit.stderr);
	assert.equal(field(field(problems[0], "basis"), "criterionQuote"), QUESTIONS[1]?.text);
	assert.deepEqual(staged.questions, [
		{
			practiceSlug: "test-practice",
			answers: [
				{
					key: "names-change",
					answer: "YES",
					summary: "The title names the change as adding a login.",
					nextStep: null,
					citations: [{ path: "evidence/metadata.json", side: null, startLine: 1, endLine: 1 }],
					corrected: true,
					refused: null,
				},
				{
					key: "names-target",
					answer: "NO",
					summary: "The record marks the change as no draft.",
					nextStep: "Mark the change as a draft until it is ready.",
					citations: [{ path: "evidence/metadata.json", side: null, startLine: 1, endLine: 1 }],
					corrected: false,
					refused: null,
				},
			],
		},
	]);
	assert.deepEqual(capturedLines(cwd, "admission"), [1], exit.stderr);
});

/** A last answer whose quote is not on the line it cites, as the runtime's own check reads it. */
const UNCHECKED_NO = {
	answer: "no",
	summary: "The title names no ticket.",
	citations: [cite("Remove logout")],
	nextStep: "Name the ticket in the title.",
	prerequisite: null,
};

const asked = (cwd: string) =>
	capturedLines(cwd, "model-requests").map((call) => [
		field(call, "question"),
		field(call, "correction"),
	]);

/** The tools of a session that judges a whole practice, also as a call. A question session offers none of them. */
const OTHER_TOOL =
	/`(?:read|grep|find|ls|bash|codemode)`|\b(?:read|grep|find|ls)\(|\bgrep tool\b|\btools\.\w+\(|\b(?:bash|codemode|submit_result|upsert_problem|remove_problem|read_problem)\b/u;

/** What tells a session that it can open something beside the brief: a file, the checkout or the change. */
const OPEN_ELSEWHERE =
	/\bGit\b|\b(?:readable|reading them again|checkout|read a file|governed tools)\b/u;

void test("a question session is told of its answer tool alone, and to answer from the brief alone", async (t) => {
	const { cwd, exit } = await reviewByQuestions(t);

	const calls = capturedLines(cwd, "model-requests");
	assert.equal(calls.length, 3, exit.stderr);
	for (const call of calls) {
		const system = String(field(call, "system"));
		assert.doesNotMatch(system, OTHER_TOOL);
		assert.doesNotMatch(system, OPEN_ELSEWHERE);
		assert.match(system, /`answer_question`/u);
		assert.match(system, /Answer from the brief alone/u);
	}
});

void test("a question session's brief is all that it can read, also when the review captured the checkout", async (t) => {
	const { cwd, exit } = await reviewByQuestions(t);

	const calls = capturedLines(cwd, "model-requests");
	assert.equal(calls.length, 3, exit.stderr);
	for (const call of calls) {
		const turn = String(field(call, "turn"));
		assert.doesNotMatch(turn, OTHER_TOOL);
		assert.doesNotMatch(turn, OPEN_ELSEWHERE);
		assert.match(
			turn,
			/Every captured file of this practice is shown whole, and nothing else is open to you\./u,
		);
		// The record that the answers cite is in the brief, under the path that they cite.
		assert.ok(turn.includes("### `evidence/metadata.json`"));
		assert.doesNotMatch(turn, /captured only in part|must have searched/u);
	}
});

void test("a question session is told which source was captured only in part, and claims no absence from it", async (t) => {
	const { cwd, exit } = await reviewByQuestions(t, ANSWERS, {}, undefined, {
		kind: "scm.pull-request.core",
		state: { completeness: "PARTIAL", limitations: ["NOT_CAPTURED"] },
	});

	const [call] = capturedLines(cwd, "model-requests");
	const turn = String(field(call, "turn"));
	assert.match(
		turn,
		/A source that was captured only in part can hold more than its files show: never say that something is absent from it\./u,
		exit.stderr,
	);
	assert.match(
		turn,
		/- `scm\.pull-request\.core` \(captured only in part\): `evidence\/metadata\.json`/u,
	);
	assert.match(turn, /- `scm\.pull-request\.diff`: `work\/change\/`/u);
	// The rule of the prompt names the same words as the brief.
	assert.match(
		String(field(call, "system")),
		/captured only in part or too large to show\s+can hold more than you see: never say that something is absent from it/u,
	);
});

for (const [extent, words] of [
	[
		"PART_OF_PAGE",
		"Only a part of the board was sent. Nothing is known about the rest. Call something missing only in the part that was sent, never on the page or the board.",
	],
	["WHOLE_PAGE", "One whole page was sent. If the file has other pages, they were not sent."],
] as const) {
	void test(`a question session reads beside the work that its extent is ${extent}`, async (t) => {
		const { cwd, exit } = await reviewByQuestions(t, ANSWERS, {}, undefined, {
			kind: "scm.pull-request.core",
			state: { completeness: "COMPLETE", extent },
		});

		const [call] = capturedLines(cwd, "model-requests");
		const turn = String(field(call, "turn"));
		assert.ok(turn.includes(`### \`evidence/metadata.json\`\n${words}\n\`\`\``), exit.stderr);
		// The extent is no limit of the reading: what was sent was read whole.
		assert.doesNotMatch(turn, /captured only in part/u);
	});
}

/** The refusal that the second call of a question reads. */
function correctionOf(cwd: string): string {
	const call = capturedLines(cwd, "model-requests").find(
		(entry) => field(entry, "correction") === true,
	);
	return String(field(call, "turn")).split("### Correction")[1] ?? "";
}

/** What a correction must not tell a session that can only answer. */
const OTHER_WORK = /\bsubmit\b|\bsearch over\b|evidence\.search|COULD_NOT_DETERMINE|\bmanifest\b/u;

for (const [what, citation] of [
	["a record without its folder", { path: "metadata.json", startLine: 1, quote: "Add login" }],
	["a record that does not exist", { path: "evidence/none.json", startLine: 1, quote: "Add" }],
	["a line that does not hold the quote", cite("Remove logout")],
	["a line past the end of the record", { ...cite("Add login"), startLine: 99, endLine: 98 }],
	[
		"a file of the checkout",
		{ path: "repos/primary/src/Checked.java", startLine: 2, quote: "checked(token);" },
	],
	["a Git file", { path: "repos/primary/.git/HEAD", startLine: 1, quote: "ref" }],
	["a changed line that differs", { path: "src/Auth.java", startLine: 10, quote: "secure();" }],
] as const) {
	void test(`the correction of an answer that cites ${what} names no tool that the session lacks`, async (t) => {
		const wrong = { ...UNCHECKED_NO, answer: "yes", nextStep: null, citations: [citation] };
		const { cwd, exit } = await reviewByQuestions(t, [wrong, ...ANSWERS.slice(1)]);

		assert.deepEqual(asked(cwd).slice(0, 2), [
			["1", false],
			["1", true],
		]);
		const correction = correctionOf(cwd);
		assert.doesNotMatch(correction, OTHER_TOOL, exit.stderr);
		assert.doesNotMatch(correction, OTHER_WORK);
		assert.match(correction, /Answer it again from the brief alone\./u);
	});
}

void test("an answer of no about a part that the review did not read asks only for what an answer can do", async (t) => {
	const unread = {
		...UNCHECKED_NO,
		summary: "The ticket rule is unverified for 3 of 4 commits; their messages were not read.",
		citations: [cite("Add login")],
	};
	const { cwd, exit } = await reviewByQuestions(t, [unread, ...ANSWERS.slice(1)]);

	assert.deepEqual(asked(cwd).slice(0, 2), [
		["1", false],
		["1", true],
	]);
	const correction = correctionOf(cwd);
	assert.match(correction, /did not read, not a defect it confirmed/u, exit.stderr);
	assert.match(correction, /answer open and name the part in nextStep/u);
	assert.doesNotMatch(correction, OTHER_TOOL);
	assert.doesNotMatch(correction, OTHER_WORK);
});

for (const reason of [
	"met_on_incomplete_capture",
	"consulted_source_unread",
	"absence_not_searched",
	"absence_hits_unexplained",
	"absence_unbounded",
	"problem_unconfirmed",
]) {
	void test(`admission's ${reason} asks a question session only for what an answer can do`, async (t) => {
		// The first answer holds, so the correction is still left when the no is kept.
		const { cwd, exit } = await reviewByQuestions(
			t,
			[ANSWERS[1] ?? {}, ANSWERS[2] ?? {}, ANSWERS[2] ?? {}],
			{ PI_HOST_CHECK_REFUSALS: JSON.stringify([{ reason, message: "The claim says too much." }]) },
		);

		assert.deepEqual(
			asked(cwd),
			[
				["1", false],
				["2", false],
				["2", true],
			],
			exit.stderr,
		);
		const correction = correctionOf(cwd);
		assert.match(correction, /The claim says too much\./u);
		assert.match(correction, /answer open/u);
		assert.doesNotMatch(correction, OTHER_TOOL);
		assert.doesNotMatch(correction, OTHER_WORK);
	});
}

/** What admission refuses of the kept result. Its message quotes the work, as a real refusal can. */
const SOURCE_UNAVAILABLE = [
	{
		reason: "source_unavailable",
		message: 'The capture left out part of the record that "is_draft":false would need.',
	},
];

/** The practice's one execution: how it stopped and the error that the server stores. */
function execution(cwd: string) {
	const [entry] = executionReportSchema.parse(
		readJsonFile(cwd, "out/practice-scripts.json"),
	).practices;
	assert.ok(entry);
	return { stopReason: entry.stopReason, error: entry.error };
}

void test("a refusal of admission after the correction is spent stages the draft for admission to withhold", async (t) => {
	const { cwd, exit } = await reviewByQuestions(t, ANSWERS, {
		PI_HOST_CHECK_REFUSALS: JSON.stringify(SOURCE_UNAVAILABLE),
	});

	// The first answer spent the correction. Admission's refusal of the kept Not met asks no question again.
	assert.deepEqual(asked(cwd), [
		["1", false],
		["1", true],
		["2", false],
	]);
	assert.equal(capturedLines(cwd, "checked").length, 1, exit.stderr);
	assert.equal(exit.status, 0, exit.stderr);
	assert.equal(execution(cwd).stopReason, null, exit.stderr);
	// Staging takes the draft, and admission records its own code when it withholds it.
	const staged = stagedRequest(cwd);
	const { results, nonResults } = staged;
	assert.ok(Array.isArray(results) && results.length === 1, exit.stderr);
	assert.deepEqual(nonResults, []);
	assert.equal(field(field(results[0], "candidate"), "outcome"), "NOT_MET");
	assert.deepEqual(capturedLines(cwd, "admission"), [1], exit.stderr);
	// Admission's refusal text stays with admission: nothing staged carries it.
	assert.doesNotMatch(JSON.stringify(capturedLines(cwd, "staging")), /capture left out/u);
});

void test("a last answer that fails the runtime's check twice stops the review with a fixed error", async (t) => {
	const { cwd, exit } = await reviewByQuestions(t, [UNCHECKED_NO, UNCHECKED_NO]);

	assert.deepEqual(asked(cwd), [
		["1", false],
		["1", true],
	]);
	assert.deepEqual(
		execution(cwd),
		{ stopReason: "unchecked-answer", error: "an answer of test-practice failed its check" },
		exit.stderr,
	);
	// Nothing reached admission, and the stored error names no refused text of the work.
	assert.equal(capturedLines(cwd, "checked").length, 0, exit.stderr);
	assert.doesNotMatch(JSON.stringify(capturedLines(cwd, "staging")), /Remove logout|ticket/u);
});

void test("a host read that fails as the result is kept ends the review unavailable and spends no correction", async (t) => {
	const { cwd, exit } = await reviewByQuestions(t, ANSWERS.slice(2), {
		PI_HOST_FAILING_READ: JSON.stringify({ path: "evidence/metadata.json", skip: 0 }),
	});

	assert.deepEqual(asked(cwd), [["1", false]], exit.stderr);
	assert.match(
		exit.stderr,
		/practice\.result_refused practice=0 reason_chars=\d+ reason=host_check_failed verification_step=verify_citation/u,
	);
	assert.deepEqual(
		execution(cwd),
		{
			stopReason: "unavailable",
			error: "the check of the result of test-practice did not finish (host_check_failed)",
		},
		exit.stderr,
	);
	// An unavailable practice is not staged, so a later attempt can review it.
	assert.deepEqual(capturedLines(cwd, "staging"), []);
});

void test("a practice with questions that reads the repository files ends too large and asks nothing", async (t) => {
	const { cwd, exit } = await reviewByQuestions(t, ANSWERS, {}, [
		"scm.pull-request.core",
		"scm.repository.tree",
	]);

	// Each answer cites lines of the brief, and no brief holds the checkout.
	assert.deepEqual(asked(cwd), [], exit.stderr);
	assert.equal(exit.status, 0, exit.stderr);
	assert.deepEqual(
		execution(cwd),
		{ stopReason: "too-large", error: "a source of test-practice is not in its brief whole" },
		exit.stderr,
	);
	// The stop is final: staging records the practice as a non-result, with no answer and no result.
	const { results, nonResults, questions } = stagedRequest(cwd);
	assert.deepEqual(results, []);
	assert.deepEqual(nonResults, [{ practiceSlug: "test-practice", reason: "EVIDENCE_TOO_LARGE" }]);
	assert.equal(questions, undefined);
});
