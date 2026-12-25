import assert from "node:assert/strict";
import { mkdtempSync, realpathSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import test from "node:test";

import { PASSES_UNSETTLED } from "../../../main/resources/agent/pi-review-passes.ts";
import {
	capturedLines,
	field,
	readJsonFile,
	runRunner,
	type SessionScript,
	SESSION_CANDIDATE,
	stagePractices,
} from "./program-host-runner.ts";

import { executionReportSchema } from "../../../../../../docker/agents/practice-scripts/lib/core/contract.ts";
import { z } from "../../../../../../docker/agents/practice-scripts/lib/core/practice-script.ts";

const SLUG = "test-practice";
const TEAM = "team.board";

const cited = (startLine: number, quote: string) => [
	{ path: "evidence/metadata.json", startLine, quote },
];
const NOT_MET = SESSION_CANDIDATE;
const MET = {
	outcome: "MET",
	summary: "The title names the change",
	explanation: "The title says that the change adds a login.",
	citations: cited(1, "Add login"),
	evidence: {},
};
const UNDETERMINED = {
	outcome: "COULD_NOT_DETERMINE",
	summary: "The record does not show how the login is checked",
	explanation: "The record names the change and not how it checks a login.",
	citations: cited(1, "Add login"),
	evidence: {
		openQuestions: [
			{ openQuestion: "How is the login checked?", wouldSettleIt: "The change to the login." },
		],
	},
};
const INAPPLICABLE = {
	outcome: "DOES_NOT_APPLY",
	summary: "The record names no interface",
	explanation: "The record names a change to the login and no interface.",
	citations: cited(1, '"is_draft":false'),
	evidence: {
		inapplicability: {
			consulted: ["scm.pull-request.core"],
			prerequisite: "an interface",
			ruledOutBy: "The record names a change to the login.",
		},
	},
};
/** A citation of words that the record does not hold: the host refuses each of these submissions. */
const REFUSED = { ...MET, citations: cited(1, "Remove logout") };

type Pass = NonNullable<SessionScript["passes"]>[number];
const says = (candidate: unknown): Pass => ({ submits: [candidate] });

const debugSchema = z.looseObject({
	reviewPasses: z.array(
		z.strictObject({
			practice: z.string(),
			passes: z.array(z.record(z.string(), z.string())),
			kept: z.union([z.number(), z.literal("runner"), z.null()]),
			end: z.string(),
		}),
	),
	practiceSources: z.record(
		z.string(),
		z.array(z.looseObject({ path: z.string(), read: z.string() })),
	),
	turns: z.array(
		z.looseObject({ calls: z.number(), stoppedBy: z.string().nullable(), modelError: z.boolean() }),
	),
	usageTotals: z.looseObject({ totalCalls: z.number() }),
});

/** Reviews one practice of a work with sessions that do what `passes` says, in turn. */
async function review(
	t: test.TestContext,
	passes: readonly Pass[],
	{
		itemKind = TEAM,
		env = {},
	}: { itemKind?: string | undefined; env?: Record<string, string> } = {},
) {
	const cwd = realpathSync(mkdtempSync(path.join(tmpdir(), "pi-review-passes-")));
	t.after(() => {
		rmSync(cwd, { recursive: true, force: true });
	});
	stagePractices(cwd, [{ slug: SLUG, itemKind, session: { passes: [...passes] } }]);
	const exit = await runRunner(cwd, {}, env);
	return ended(cwd, exit.stderr);
}

function ended(cwd: string, stderr: string) {
	const [execution] = executionReportSchema.parse(
		readJsonFile(cwd, "out/practice-scripts.json"),
	).practices;
	assert.ok(execution, stderr);
	const debug = debugSchema.parse(readJsonFile(cwd, "out/runner-debug.json"));
	const bodies = capturedLines(cwd, "staging").map((entry) => field(entry, "body"));
	const results = bodies.flatMap((body) => {
		const staged = field(body, "results");
		return Array.isArray(staged) ? staged.map((entry: unknown) => field(entry, "candidate")) : [];
	});
	return {
		cwd,
		stderr,
		execution,
		debug,
		bodies,
		results,
		sessions: capturedLines(cwd, "prompts").length,
	};
}

/** The practice has no result, and the server stores the reason of the pass that failed. */
function assertNoResult(run: ReturnType<typeof ended>, reason: string) {
	assert.deepEqual(run.results, [], run.stderr);
	assert.equal(run.execution.stopReason, reason, run.stderr);
}

/** The one stated result has these fields. */
function assertResult(run: ReturnType<typeof ended>, expected: Record<string, unknown>) {
	assert.equal(run.results.length, 1, run.stderr);
	for (const [key, value] of Object.entries(expected)) {
		assert.deepEqual(field(run.results[0], key), value, `${key}\n${run.stderr}`);
	}
}

void test("two passes with the same outcome end the review, and the first is the result", async (t) => {
	const run = await review(t, [says(MET), says({ ...MET, summary: "A second wording" })]);

	assertResult(run, { outcome: "MET", summary: MET.summary });
	assert.equal(run.sessions, 2);
	assert.deepEqual(run.debug.reviewPasses, [
		{
			practice: SLUG,
			passes: [{ outcome: "MET" }, { outcome: "MET" }],
			kept: 1,
			end: "same_outcome",
		},
	]);
});

void test("a third pass decides between two outcomes, and the first pass of the majority is kept whole", async (t) => {
	const run = await review(t, [
		says(NOT_MET),
		{ ...says(MET), reads: "work/change/diff.patch" },
		says({ ...MET, summary: "A second wording" }),
	]);

	assertResult(run, { outcome: "MET", summary: MET.summary });
	assert.equal(run.sessions, 3);
	assert.deepEqual(run.debug.reviewPasses, [
		{
			practice: SLUG,
			passes: [{ outcome: "NOT_MET" }, { outcome: "MET" }, { outcome: "MET" }],
			kept: 2,
			end: "majority",
		},
	]);
	// Only the second pass read the change.
	const read = run.debug.practiceSources[SLUG]?.find(({ path: file }) =>
		file.endsWith("diff.patch"),
	);
	assert.equal(read?.read, "complete", JSON.stringify(run.debug.practiceSources));
	// The server stores what the three passes used, and the reads of the kept one.
	assert.equal(run.execution.reviewSessions?.modelCalls, 3);
	assert.equal(run.debug.usageTotals.totalCalls, 3);
	assert.equal(run.execution.coverageReached.reads, 1);
});

void test("three different outcomes leave the runner's own result, with the first citation of a pass", async (t) => {
	const run = await review(t, [says(NOT_MET), says(MET), says(INAPPLICABLE)]);

	assertResult(run, {
		outcome: "COULD_NOT_DETERMINE",
		summary: PASSES_UNSETTLED.summary,
		explanation: PASSES_UNSETTLED.explanation,
		problems: undefined,
		evidence: {
			openQuestions: [
				{
					openQuestion: PASSES_UNSETTLED.openQuestion,
					wouldSettleIt: PASSES_UNSETTLED.wouldSettleIt,
				},
			],
		},
	});
	const citations = field(run.results[0], "citations");
	assert.ok(Array.isArray(citations) && citations.length === 1);
	assert.equal(field(citations[0], "quote"), "Add login");
	const [trace] = run.debug.reviewPasses;
	assert.deepEqual([trace?.kept, trace?.end], ["runner", "three_outcomes"]);
});

void test("a pass that could not determine the outcome is kept whole when no two agree", async (t) => {
	const run = await review(t, [says(NOT_MET), says(UNDETERMINED), says(MET)]);

	assertResult(run, { outcome: "COULD_NOT_DETERMINE", summary: UNDETERMINED.summary });
	const [trace] = run.debug.reviewPasses;
	assert.deepEqual([trace?.kept, trace?.end], [2, "three_outcomes"]);
});

for (const [what, failing, reason, noResult] of [
	[
		"whose submissions are all refused",
		{ submits: Array.from({ length: 8 }, () => REFUSED) },
		"off-format",
		"off-format",
	],
	["over its budget", { does: "budget" }, "budget", "budget"],
	["that no provider answers", { does: "unreachable" }, "unavailable", "unavailable"],
] as const satisfies readonly (readonly [string, Pass, string, string])[]) {
	void test(`a second pass ${what} ends the practice without a result`, async (t) => {
		const run = await review(t, [says(MET), failing, says(MET)]);

		assertNoResult(run, reason);
		assert.deepEqual(run.debug.reviewPasses, [
			{
				practice: SLUG,
				passes: [{ outcome: "MET" }, { noResult }],
				kept: null,
				end: "second_pass_failed",
			},
		]);
	});
}

void test("a first pass without a result ends the practice with no second pass", async (t) => {
	const run = await review(t, [{ does: "silent" }, says(MET), says(MET)]);

	assertNoResult(run, "off-format");
	assert.equal(run.debug.turns.length, 1);
	assert.equal(run.debug.reviewPasses[0]?.end, "first_pass_failed");
});

for (const [number, end] of [
	[2, "second_pass_failed"],
	[3, "third_pass_failed"],
] as const) {
	void test(`the end of the run during pass ${number} leaves no result`, async (t) => {
		const earlier = [NOT_MET, MET].slice(0, number - 1);
		const run = await review(t, [...earlier.map(says), { does: "hang" }], {
			env: { PI_HOST_CLOCK: JSON.stringify({ after: { prompts: number }, to: 65_000 }) },
		});

		assertNoResult(run, "deadline");
		assert.deepEqual(run.debug.reviewPasses, [
			{
				practice: SLUG,
				passes: [...earlier.map(({ outcome }) => ({ outcome })), { noResult: "deadline" }],
				kept: null,
				end,
			},
		]);
	});
}

void test("a third pass without a result leaves the cautious result", async (t) => {
	const run = await review(t, [says(NOT_MET), says(MET), { does: "budget" }]);

	assertResult(run, { outcome: "COULD_NOT_DETERMINE", summary: PASSES_UNSETTLED.summary });
	assert.deepEqual(run.debug.reviewPasses, [
		{
			practice: SLUG,
			passes: [{ outcome: "NOT_MET" }, { outcome: "MET" }, { noResult: "budget" }],
			kept: "runner",
			end: "third_pass_failed",
		},
	]);
});

void test("the refusals and the use of one pass do not count for the next", async (t) => {
	// Seven refusals are one below the limit; a second pass that inherits them is blocked at its first.
	const almostBlocked = [...Array.from({ length: 7 }, () => REFUSED), MET];
	const run = await review(t, [{ submits: almostBlocked }, { submits: almostBlocked }]);

	assertResult(run, { outcome: "MET", summary: MET.summary });
	assert.equal(run.debug.turns.length, 2);
	assert.deepEqual(
		run.debug.turns.map(({ calls }) => calls),
		[1, 1],
	);
});

const answer = (verdict: "yes" | "no", summary: string) => ({
	answer: verdict,
	summary,
	citations: cited(1, "Add login"),
	nextStep: verdict === "no" ? "Name what the change can break." : null,
	prerequisite: null,
});

void test("the answers staged for a trial come from the kept pass", async (t) => {
	const cwd = realpathSync(mkdtempSync(path.join(tmpdir(), "pi-review-passes-")));
	t.after(() => {
		rmSync(cwd, { recursive: true, force: true });
	});
	stagePractices(cwd, [
		{
			slug: SLUG,
			itemKind: TEAM,
			questions: [{ key: "names-change", text: "Does the title name the change?" }],
			session: {
				answers: [
					answer("no", "The first pass says no."),
					answer("yes", "The second pass says yes."),
					answer("yes", "The third pass says yes."),
				],
			},
		},
	]);
	writeFileSync(
		path.join(cwd, "pi-provider.json"),
		JSON.stringify({
			apiProtocol: "openai-completions",
			modelId: "test-model",
			forcedToolChoice: true,
		}),
	);
	const exit = await runRunner(cwd, {}, { PI_HOST_REAL_SDK: cwd });
	const run = ended(cwd, exit.stderr);

	assertResult(run, { outcome: "MET" });
	assert.equal(run.debug.reviewPasses[0]?.kept, 2);
	const questions = field(run.bodies[0], "questions");
	assert.match(JSON.stringify(questions), /The second pass says yes\./u);
	assert.doesNotMatch(JSON.stringify(questions), /The (?:first|third) pass/u);
});

void test("work that is not a team's gets one pass", async (t) => {
	const run = await review(t, [says(MET), says(NOT_MET)], { itemKind: "scm.pull_request" });

	assertResult(run, { outcome: "MET", summary: MET.summary });
	assert.equal(run.sessions, 1);
	assert.deepEqual(run.debug.reviewPasses, []);
});
