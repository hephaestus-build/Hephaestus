import assert from "node:assert/strict";
import { mkdtempSync, realpathSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import test from "node:test";

import {
	capturedLines,
	field,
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

/** One practice with questions, on the real SDK, against a model that answers from ANSWERS. */
async function reviewByQuestions(t: test.TestContext) {
	const cwd = realpathSync(mkdtempSync(path.join(tmpdir(), "pi-question-sessions-")));
	t.after(() => rmSync(cwd, { recursive: true, force: true }));
	stagePractices(cwd, [{ slug: "test-practice", questions: QUESTIONS }]);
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
		{ PI_HOST_REAL_SDK: cwd, PI_HOST_ANSWERS: JSON.stringify(ANSWERS) },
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
