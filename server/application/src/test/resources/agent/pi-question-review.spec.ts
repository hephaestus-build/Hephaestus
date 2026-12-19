import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";

import {
	UnratedError,
	z,
} from "../../../../../../docker/agents/practice-scripts/lib/core/practice-script.ts";
import { HostCheckError } from "../../../main/resources/agent/pi-error-text.ts";
import {
	APPLICABILITY_UNSETTLED,
	answerOf,
	checkRefusal,
	deriveSubmission,
	dutyQuoted,
	type PracticeFacts,
	type PracticeQuestion,
	type QuestionAnswer,
	prerequisiteQuoted,
	reviewByQuestions,
} from "../../../main/resources/agent/pi-question-review.ts";
import { RefusalError } from "../../../main/resources/agent/pi-result-normalize.ts";
import {
	asRefusal,
	VerificationTimeoutError,
	verificationFailure,
} from "../../../main/resources/agent/pi-result-tools.ts";

const QUESTIONS: PracticeQuestion[] = [
	{ key: "names-goal", text: "Does the description name the goal of the change?" },
	{ key: "names-risk", text: "Does the description name what the change can break?" },
	{ key: "names-check", text: "Does the description say how the change was checked?" },
];

const FACTS: PracticeFacts = {
	criteria: "A pull request that changes behavior explains its goal, its risk and its check.",
	sourceKinds: () => ["scm.pull-request.description"],
};

const cite = (line: number) => ({
	path: "work/context/description.md",
	startLine: line,
	quote: `line ${line}`,
});

function answer(kind: QuestionAnswer["answer"], line = 1, extra: Partial<QuestionAnswer> = {}) {
	return {
		answer: kind,
		summary: `The description shows it at line ${line}.`,
		citations: [cite(line)],
		nextStep: kind === "no" || kind === "open" ? "Add one sentence that says it." : null,
		prerequisite: null,
		...extra,
	} satisfies QuestionAnswer;
}

/**
 * Asks from a script of answers and records each call. A check, and the keeping of the last answer's result, refuse
 * what `refuse` names.
 */
function port(
	script: (QuestionAnswer | null)[],
	refuse: (raw: Record<string, unknown>) => string | null = () => null,
	admission = false,
) {
	const asked: { index: number; earlier: number; correction: string | null }[] = [];
	const kept: unknown[] = [];
	return {
		asked,
		kept,
		port: {
			ask: async (
				_question: PracticeQuestion,
				index: number,
				earlier: readonly QuestionAnswer[],
				correction: string | null,
			) => {
				asked.push({ index, earlier: earlier.length, correction });
				const next = script.shift();
				assert.notEqual(next, undefined, "the review asked more often than the script answers");
				return next ?? null;
			},
			check: async (raw: Record<string, unknown>) => refuse(raw),
			keep: async (raw: Record<string, unknown>) => {
				kept.push(raw.outcome);
				const reason = refuse(raw);
				return reason === null ? null : { reason, admission };
			},
		},
	};
}

void test("all yes is Met, with every answer's citations, one call per question", async () => {
	const { asked, port: questions } = port([answer("yes", 1), answer("yes", 2), answer("yes", 3)]);
	const review = await reviewByQuestions(QUESTIONS, FACTS, questions);
	assert.equal(review.kind, "result");
	assert.equal(review.submission.outcome, "MET");
	assert.deepEqual(review.submission.citations, [cite(1), cite(2), cite(3)]);
	assert.deepEqual(
		asked.map((call) => [call.index, call.earlier]),
		[
			[0, 0],
			[1, 1],
			[2, 2],
		],
	);
	assert.deepEqual(
		review.answers.map((kept) => kept.answer),
		["YES", "YES", "YES"],
	);
});

void test("the first no stops the questions and names its question as the duty", async () => {
	const { asked, port: questions } = port([answer("yes", 1), answer("no", 4)]);
	const review = await reviewByQuestions(QUESTIONS, FACTS, questions);
	assert.equal(review.kind, "result");
	assert.equal(asked.length, 2);
	assert.equal(review.submission.outcome, "NOT_MET");
	assert.deepEqual(review.submission.problems, [
		{
			key: QUESTIONS[1]?.key,
			severity: "MINOR",
			summary: "The description shows it at line 4.",
			explanation: "The description shows it at line 4.",
			citations: [cite(4)],
			basis: {
				type: "duty",
				criterionQuote: QUESTIONS[1]?.text,
				event: 0,
				explanation: "The description shows it at line 4.",
			},
			nextStep: "Add one sentence that says it.",
		},
	]);
});

void test("an open answer is Could not determine, settled by its next step", async () => {
	const { port: questions } = port([answer("open", 2)]);
	const review = await reviewByQuestions(QUESTIONS, FACTS, questions);
	assert.equal(review.kind, "result");
	assert.equal(review.submission.outcome, "COULD_NOT_DETERMINE");
	assert.deepEqual(review.submission.evidence, {
		openQuestions: [
			{ openQuestion: QUESTIONS[0]?.text, wouldSettleIt: "Add one sentence that says it." },
		],
	});
});

void test("does not apply holds only at the first question, with a prerequisite quoted from the criteria", () => {
	const quoted = answer("inapplicable", 1, {
		prerequisite: "A pull request that changes behavior",
	});
	assert.deepEqual(deriveSubmission(QUESTIONS, [quoted], FACTS).evidence, {
		inapplicability: {
			consulted: ["scm.pull-request.description"],
			prerequisite: "A pull request that changes behavior",
			ruledOutBy: "The description shows it at line 1.",
		},
	});
	for (const answers of [
		[answer("inapplicable", 1)],
		[answer("inapplicable", 1, { prerequisite: "words the criteria do not hold" })],
		// A word that the criteria hold names no subject, nor does part of a word.
		[answer("inapplicable", 1, { prerequisite: "its" })],
		[answer("inapplicable", 1, { prerequisite: "ull request that" })],
		[
			answer("yes", 1),
			answer("inapplicable", 2, { prerequisite: "A pull request that changes behavior" }),
		],
	]) {
		const submission = deriveSubmission(QUESTIONS, answers, FACTS);
		assert.equal(submission.outcome, "COULD_NOT_DETERMINE");
		assert.deepEqual(submission.evidence, {
			openQuestions: [
				{
					openQuestion: QUESTIONS[answers.length - 1]?.text,
					wouldSettleIt: APPLICABILITY_UNSETTLED,
				},
			],
		});
	}
});

void test("a refused answer gets one correction that names the refusal, then the review goes on", async () => {
	let checks = 0;
	const { asked, port: questions } = port(
		[answer("yes", 9), answer("yes", 1), answer("yes", 2), answer("yes", 3)],
		() => {
			checks += 1;
			return checks === 1 ? "line 9 does not hold that text" : null;
		},
	);
	const review = await reviewByQuestions(QUESTIONS, FACTS, questions);
	assert.equal(review.kind, "result");
	assert.deepEqual(
		asked.map((call) => call.correction),
		[null, "line 9 does not hold that text", null, null],
	);
	assert.deepEqual(
		review.answers.map((kept) => kept.corrected),
		[true, false, false],
	);
});

void test("a second refused answer stops the review as an unchecked answer and keeps no claim", async () => {
	let checks = 0;
	const { asked, port: questions } = port(
		[answer("yes", 1), answer("yes", 9), answer("yes", 8)],
		() => {
			checks += 1;
			return checks === 1 ? null : "the quote is not on the cited line";
		},
	);
	const review = await reviewByQuestions(QUESTIONS, FACTS, questions);
	assert.equal(asked.length, 3);
	assert.deepEqual(review.kind === "stopped" ? review.reason : review.kind, "unchecked-answer");
	assert.deepEqual(review.answers.at(-1), {
		key: "names-risk",
		answer: null,
		summary: null,
		nextStep: null,
		citations: [],
		corrected: true,
		refused: "EVIDENCE",
	});
});

void test("a correction is spent once per practice, not once per question", async () => {
	let checks = 0;
	const { port: questions } = port([answer("yes", 9), answer("yes", 1), answer("yes", 8)], () => {
		checks += 1;
		return checks === 1 || checks === 3 ? "refused" : null;
	});
	const review = await reviewByQuestions(QUESTIONS, FACTS, questions);
	assert.equal(review.kind, "stopped");
});

void test("the answer that ends the questions is kept, not only checked, and the ones before it are not", async () => {
	const seen: unknown[] = [];
	const { kept, port: questions } = port([answer("yes", 1), answer("no", 4)], (raw) => {
		seen.push(raw.outcome);
		return null;
	});
	const review = await reviewByQuestions(QUESTIONS, FACTS, questions);
	assert.equal(review.kind, "result");
	// The first answer's Met is only checked; the last answer's Not met is kept, and not checked first.
	assert.deepEqual(seen, ["MET", "NOT_MET"]);
	assert.deepEqual(kept, ["NOT_MET"]);
});

void test("a refusal to keep the last answer's result spends the correction and asks that question again", async () => {
	let keeps = 0;
	const {
		asked,
		kept,
		port: questions,
	} = port([answer("no", 9), answer("no", 1)], (raw) => {
		if (raw.outcome !== "NOT_MET") {
			return null;
		}
		keeps += 1;
		return keeps === 1 ? "source_unavailable: the capture left out part of the change" : null;
	});
	const review = await reviewByQuestions(QUESTIONS, FACTS, questions);
	assert.equal(review.kind, "result");
	assert.deepEqual(kept, ["NOT_MET", "NOT_MET"]);
	assert.deepEqual(
		asked.map((call) => [call.index, call.correction]),
		[
			[0, null],
			[0, "source_unavailable: the capture left out part of the change"],
		],
	);
	assert.equal(review.answers[0]?.corrected, true);
});

void test("a refusal to keep the last answer's result after the correction is spent stops the review", async () => {
	const { asked, port: questions } = port(
		[answer("yes", 9), answer("yes", 1), answer("no", 2)],
		(raw) => {
			if (raw.outcome === "NOT_MET") {
				return "source_unavailable";
			}
			// The first answer's check spends the correction.
			return asked.length === 1 ? "line 9" : null;
		},
	);
	const review = await reviewByQuestions(QUESTIONS, FACTS, questions);
	assert.equal(asked.length, 3);
	assert.deepEqual(review.kind === "stopped" ? review.reason : review.kind, "unchecked-answer");
	assert.equal(review.answers.at(-1)?.refused, "EVIDENCE");
});

void test("admission's refusal after the correction is spent leaves the kept result to staging", async () => {
	const {
		asked,
		kept,
		port: questions,
	} = port(
		[answer("yes", 9), answer("yes", 1), answer("no", 2)],
		(raw) => {
			if (raw.outcome === "NOT_MET") {
				return "source_unavailable";
			}
			return asked.length === 1 ? "line 9" : null;
		},
		true,
	);
	const review = await reviewByQuestions(QUESTIONS, FACTS, questions);
	assert.equal(review.kind, "result");
	assert.deepEqual(kept, ["NOT_MET"]);
	assert.deepEqual(
		review.answers.map((stored) => [stored.answer, stored.refused]),
		[
			["YES", null],
			["NO", null],
		],
	);
});

void test("no answer, or an incomplete one, gets the correction, and a second stops the review off format", async () => {
	const { asked, port: questions } = port([null, answer("no", 1, { nextStep: null })]);
	const review = await reviewByQuestions(QUESTIONS, FACTS, questions);
	assert.equal(asked.length, 2);
	assert.match(asked[1]?.correction ?? "", /answer_question/u);
	assert.deepEqual(review.kind === "stopped" ? review.reason : review.kind, "off-format");
	assert.equal(review.answers.at(-1)?.refused, "FORMAT");
});

void test("a stored answer keeps where it cites, never the quoted text", async () => {
	const { port: questions } = port([
		answer("no", 3, {
			citations: [
				{
					path: "work/change/diff.patch",
					side: "NEW",
					startLine: 3,
					endLine: 5,
					quote: "+ secret",
				},
			],
		}),
	]);
	const review = await reviewByQuestions(QUESTIONS, FACTS, questions);
	assert.deepEqual(review.answers[0]?.citations, [
		{ path: "work/change/diff.patch", side: "NEW", startLine: 3, endLine: 5 },
	]);
	assert.equal(JSON.stringify(review.answers).includes("secret"), false);
});

void test("the answer tool's arguments read as an answer only in their exact shape", () => {
	assert.deepEqual(answerOf(answer("yes")), answer("yes"));
	assert.equal(answerOf({ ...answer("yes"), answer: "maybe" }), null);
	assert.equal(answerOf("yes"), null);
	assert.equal(answerOf({ ...answer("open"), nextStep: "  " })?.nextStep, null);
});

void test("a prerequisite is a quote of whole words from the criteria, as admission reads it", () => {
	const cases = z
		.array(
			z.object({ name: z.string(), criteria: z.string(), quote: z.string(), quoted: z.boolean() }),
		)
		.parse(
			JSON.parse(readFileSync(new URL("prerequisite-quote-cases.json", import.meta.url), "utf8")),
		);
	for (const { name, criteria, quote, quoted } of cases) {
		assert.equal(prerequisiteQuoted(quote, criteria), quoted, name);
	}
});

void test("a duty quotes the criteria exactly or is a whole question, as admission reads it", () => {
	const cases = z
		.array(
			z.object({
				name: z.string(),
				criteria: z.string(),
				questions: z.array(z.string()),
				quote: z.string(),
				quoted: z.boolean(),
			}),
		)
		.parse(JSON.parse(readFileSync(new URL("duty-quote-cases.json", import.meta.url), "utf8")));
	for (const { name, criteria, questions, quote, quoted } of cases) {
		const asked = questions.map((text, index) => ({ key: `question-${index}`, text }));
		assert.equal(dutyQuoted(quote, criteria, asked), quoted, name);
	}
});

void test("a refusal of the check spends the correction, and the review goes on", async () => {
	let checks = 0;
	const { asked, port: questions } = port(
		[answer("yes", 9), answer("yes", 1), answer("yes", 2), answer("yes", 3)],
		() => {
			checks += 1;
			return checks === 1 ? checkRefusal(new RefusalError("line 9 does not hold that text")) : null;
		},
	);
	const review = await reviewByQuestions(QUESTIONS, FACTS, questions);
	assert.equal(review.kind, "result");
	assert.equal(asked[1]?.correction, "line 9 does not hold that text");
});

for (const [what, error] of [
	["timed out", new VerificationTimeoutError("verify_citation")],
	["could not read the host's files", new HostCheckError("verify_citation", new Error("EIO"))],
	["failed without a refusal", new TypeError("Cannot read properties of undefined")],
] as const) {
	void test(`a check that ${what} ends the review as unavailable and spends no correction`, async () => {
		const { asked, port: questions } = port([answer("yes", 1), answer("yes", 1)], () =>
			checkRefusal(error),
		);
		await assert.rejects(
			reviewByQuestions(QUESTIONS, FACTS, questions),
			(thrown) =>
				thrown instanceof UnratedError &&
				thrown.reason === "unavailable" &&
				!thrown.message.includes("EIO") &&
				!thrown.message.includes("Cannot read"),
		);
		assert.equal(asked.length, 1, "a check that failed asks no correction");
	});
}

void test("a check that reads only the result and the staged inputs refuses whatever it throws", () => {
	const thrown = new Error("citation path must be a captured source");
	assert.ok(asRefusal(thrown) instanceof RefusalError);
	assert.equal(asRefusal(thrown).message, thrown.message);
	const timeout = new VerificationTimeoutError("prove_searches");
	assert.equal(asRefusal(timeout), timeout);
	const hostRead = new HostCheckError("verify_citation", new Error("EIO"));
	assert.equal(asRefusal(hostRead), hostRead);
});

void test("a verification step keeps the refusal it names, and any other failure is the host's", () => {
	const refused = new RefusalError("citation does not match");
	assert.equal(verificationFailure("verify_citation", refused, false), refused);
	assert.ok(
		verificationFailure("verify_citation", new Error("EIO"), false) instanceof HostCheckError,
	);
	assert.ok(
		verificationFailure("prove_searches", new Error("EIO"), true) instanceof
			VerificationTimeoutError,
	);
	assert.ok(
		verificationFailure(
			"prove_searches",
			new DOMException("late", "TimeoutError"),
			false,
		) instanceof VerificationTimeoutError,
	);
});
