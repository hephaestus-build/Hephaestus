/**
 * A guarded review asks a practice's questions in order, one model call each. The host checks every answer, allows
 * one correction for the practice, stops at the first answer that is not yes, and derives the result itself. The
 * model never chooses the outcome: the answers do.
 */
import { RefusalError } from "./pi-result-normalize.ts";
import { CANDIDATE_LIMITS } from "./work/practice-scripts/lib/core/contract.ts";
import { isJsonObject as isRecord } from "./work/practice-scripts/lib/core/json.ts";
import { UnratedError } from "./work/practice-scripts/lib/core/practice-script.ts";

export const ANSWER_TOOL = "answer_question";

export const ANSWERS = ["yes", "no", "open", "inapplicable"] as const;
export type Answer = (typeof ANSWERS)[number];

/** At most this many citations back one answer. */
export const ANSWER_CITATIONS = 8;

export interface PracticeQuestion {
	key: string;
	text: string;
}

/** One answer, as the answer tool accepted it. Its citations are still unchecked. */
export interface QuestionAnswer {
	answer: Answer;
	summary: string;
	citations: Record<string, unknown>[];
	nextStep: string | null;
	prerequisite: string | null;
}

/** Where a cited line is. A stored answer keeps no quoted text: the trial read shows the lines, not the work. */
export interface AnswerCitation {
	path: string;
	side: "OLD" | "NEW" | null;
	startLine: number;
	endLine: number;
}

/** What a trial keeps of one question: the answer the result rests on, or the check that stopped it. */
export interface StoredAnswer {
	key: string;
	answer: Uppercase<Answer> | null;
	summary: string | null;
	nextStep: string | null;
	citations: AnswerCitation[];
	corrected: boolean;
	refused: "FORMAT" | "EVIDENCE" | null;
}

/** What the derivation reads from the practice and the runner. */
export interface PracticeFacts {
	/** The pinned criteria: a prerequisite holds only when quoted from them. */
	criteria: string;
	/** The source kinds that the runner resolves for these citations. */
	sourceKinds: (citations: readonly Record<string, unknown>[]) => string[];
}

export type QuestionReview =
	| { kind: "result"; submission: Record<string, unknown>; answers: StoredAnswer[] }
	| { kind: "stopped"; reason: "off-format" | "unchecked-answer"; answers: StoredAnswer[] };

export interface QuestionPort {
	/**
	 * Asks one question in one model call. The earlier answers carry only their checked summaries and citations. A
	 * correction names what the host refused. Null: the model sent no answer.
	 */
	ask: (
		question: PracticeQuestion,
		index: number,
		earlier: readonly QuestionAnswer[],
		correction: string | null,
	) => Promise<QuestionAnswer | null>;
	/**
	 * Checks a derived result as submit_result checks it, and keeps nothing. Null: it holds; else the reason it does
	 * not. It throws when the host could not check it, which ends the review without spending the correction.
	 */
	check: (submission: Record<string, unknown>) => Promise<string | null>;
	/**
	 * Keeps the result that the last answer decided, as submit_result keeps one. Null: it was kept; else the refusal
	 * that the correction answers. It throws as `check` throws.
	 */
	keep: (submission: Record<string, unknown>) => Promise<KeepRefusal | null>;
}

/**
 * Why a result was not kept as it is. `admission`: admission's check refused a result that the runner keeps as the
 * draft all the same. After the correction, staging takes that draft, and admission withholds it with its own code.
 */
export interface KeepRefusal {
	reason: string;
	admission: boolean;
}

/**
 * Why a check of a derived result failed. Only a refusal is about the answer, and the correction answers it. A check
 * that timed out, could not read the host's files or failed in any other way says nothing about the answer: it spends
 * no correction and ends the review as unavailable, as a failed model call would.
 */
export function checkRefusal(error: unknown): string {
	if (error instanceof RefusalError) {
		return error.message;
	}
	const kind = error instanceof Error ? error.name : typeof error;
	throw new UnratedError("unavailable", `the check of an answer did not finish (${kind})`);
}

/** Shown when an answer says the practice does not apply but the host cannot accept that. */
export const APPLICABILITY_UNSETTLED =
	"Evidence that shows whether the practice applies to this work, by the condition its criteria name.";

const oneLine = (text: string) => !/[\r\n]/u.test(text);

/** The answer tool's parameters. The citation shape is submit_result's own. */
export function answerToolSchema(citation: Record<string, unknown>) {
	return {
		type: "object",
		additionalProperties: false,
		required: ["answer", "summary", "citations"],
		properties: {
			answer: {
				type: "string",
				enum: [...ANSWERS],
				description:
					"yes: the cited lines show that the work does what the question asks. no: the cited lines show that it does not. " +
					"open: the cited lines leave the question open. inapplicable: only for the first question, when the cited lines show " +
					"that the work lacks the subject that the criteria require before the practice applies.",
			},
			summary: {
				type: "string",
				minLength: 1,
				maxLength: CANDIDATE_LIMITS.summaryChars,
				description:
					"One sentence, one line: the fact about this work that the cited lines show and that decides the answer. Never a single word.",
			},
			citations: {
				type: "array",
				minItems: 1,
				maxItems: ANSWER_CITATIONS,
				items: citation,
				description: "The lines that decide the answer, quoted exactly from the brief.",
			},
			nextStep: {
				type: ["string", "null"],
				minLength: 1,
				maxLength: CANDIDATE_LIMITS.nextStepChars,
				description:
					"Required for no: the one change to the work that would make the answer yes. Required for open: the evidence that would settle the question. null otherwise.",
			},
			prerequisite: {
				type: ["string", "null"],
				minLength: 1,
				description:
					"Required for inapplicable: the exact words of the criteria that name the subject this work lacks. null otherwise.",
			},
		},
	} as const;
}

/** Reads the answer tool's arguments; the tool's schema already holds them, so this only narrows the type. */
export function answerOf(raw: unknown): QuestionAnswer | null {
	if (!isRecord(raw)) {
		return null;
	}
	const { summary, citations, nextStep, prerequisite } = raw;
	const answer = ANSWERS.find((known) => known === raw.answer);
	if (
		answer === undefined ||
		typeof summary !== "string" ||
		!Array.isArray(citations) ||
		!citations.every(isRecord)
	) {
		return null;
	}
	return {
		answer,
		summary,
		citations,
		nextStep: typeof nextStep === "string" && nextStep.trim() !== "" ? nextStep : null,
		prerequisite:
			typeof prerequisite === "string" && prerequisite.trim() !== "" ? prerequisite : null,
	};
}

/** What makes an answer unusable before its evidence is checked. Null: it is complete. */
export function answerFormatProblem(answer: QuestionAnswer): string | null {
	if (answer.summary.trim() === "" || !oneLine(answer.summary)) {
		return "the summary must be one sentence on one line";
	}
	if (answer.citations.length === 0) {
		return "every answer cites the lines that decide it";
	}
	if ((answer.answer === "no" || answer.answer === "open") && answer.nextStep === null) {
		return answer.answer === "no"
			? "a no names the one change that would make the answer yes in nextStep"
			: "an open answer names the evidence that would settle the question in nextStep";
	}
	return null;
}

const EDGE_SPACE = /^\p{White_Space}+|\p{White_Space}+$/gu;
const WORD = /\P{White_Space}+/gu;
// One UTF-16 unit, as Java's String.charAt gives it.
const wordCharacter = (character: string | undefined) =>
	character !== undefined && /^[\p{L}\p{N}]$/u.test(character);

/**
 * Whether the criteria hold a prerequisite verbatim, as whole words, with at least
 * {@link CANDIDATE_LIMITS.prerequisiteWords} words: a single word such as "the" names no subject. Admission applies the
 * same rule again (`CandidateEvidenceVerifier.prerequisiteQuoted`), because this result crosses the sandbox boundary.
 * Both read a space as Unicode White_Space and a word character as a letter or a number, so that
 * `prerequisite-quote-cases.json` holds on both sides.
 */
export function prerequisiteQuoted(quote: string, criteria: string): boolean {
	const text = quote.replaceAll(EDGE_SPACE, "");
	if ((text.match(WORD) ?? []).length < CANDIDATE_LIMITS.prerequisiteWords) {
		return false;
	}
	for (let at = criteria.indexOf(text); at >= 0; at = criteria.indexOf(text, at + 1)) {
		if (!wordCharacter(criteria[at - 1]) && !wordCharacter(criteria[at + text.length])) {
			return true;
		}
	}
	return false;
}

/**
 * Whether a duty quotes the practice: the criteria hold the quote verbatim, or it is the whole text of one question.
 * Admission applies the same rule again (`CandidateEvidenceVerifier.dutyQuoteVerified`). `duty-quote-cases.json` holds
 * on both sides.
 */
export function dutyQuoted(
	quote: string,
	criteria: string,
	questions: readonly PracticeQuestion[],
): boolean {
	return (
		quote.search(WORD) !== -1 &&
		(criteria.includes(quote) || questions.some((question) => question.text === quote))
	);
}

function inapplicableHolds(answer: QuestionAnswer, index: number, criteria: string): boolean {
	return (
		answer.answer === "inapplicable" &&
		index === 0 &&
		answer.prerequisite !== null &&
		prerequisiteQuoted(answer.prerequisite, criteria)
	);
}

function explanationOf(questions: readonly PracticeQuestion[], answers: readonly QuestionAnswer[]) {
	return answers
		.map((answer, index) => `${questions[index]?.text ?? ""} ${answer.answer}: ${answer.summary}`)
		.join("\n")
		.slice(0, CANDIDATE_LIMITS.explanationChars);
}

function sameCitation(a: Record<string, unknown>, b: Record<string, unknown>): boolean {
	return JSON.stringify(a) === JSON.stringify(b);
}

/**
 * The result that the answers decide, in submit_result's shape. Every answer but the last is yes. All yes: Met. The
 * first no: Not met, with that question as the duty it names. Open: Could not determine. Inapplicable at the first
 * question with a prerequisite quoted from the criteria: Does not apply; anywhere else: Could not determine.
 */
export function deriveSubmission(
	questions: readonly PracticeQuestion[],
	answers: readonly QuestionAnswer[],
	facts: PracticeFacts,
): Record<string, unknown> {
	const index = answers.length - 1;
	const last = answers[index];
	const question = questions[index];
	if (last === undefined || question === undefined) {
		throw new Error("a derived result needs at least one answer");
	}
	const explanation = explanationOf(questions, answers);
	switch (last.answer) {
		case "yes": {
			const citations: Record<string, unknown>[] = [];
			for (const citation of answers.flatMap((answer) => answer.citations)) {
				if (!citations.some((kept) => sameCitation(kept, citation))) {
					citations.push(citation);
				}
			}
			return {
				outcome: "MET",
				summary: last.summary,
				explanation,
				citations: citations.slice(0, CANDIDATE_LIMITS.resultCitations),
				evidence: {},
			};
		}
		case "no": {
			return {
				outcome: "NOT_MET",
				summary: last.summary,
				explanation,
				citations: [],
				problems: [
					{
						key: question.key,
						severity: "MINOR",
						summary: last.summary,
						explanation: last.summary,
						citations: last.citations,
						basis: {
							type: "duty",
							criterionQuote: question.text,
							event: 0,
							explanation: last.summary,
						},
						...(last.nextStep === null ? {} : { nextStep: last.nextStep }),
					},
				],
				evidence: {},
			};
		}
		case "open": {
			return {
				outcome: "COULD_NOT_DETERMINE",
				summary: last.summary,
				explanation,
				citations: last.citations,
				evidence: {
					openQuestions: [
						{
							openQuestion: question.text.slice(0, CANDIDATE_LIMITS.openQuestionChars),
							wouldSettleIt: (last.nextStep ?? APPLICABILITY_UNSETTLED).slice(
								0,
								CANDIDATE_LIMITS.openQuestionChars,
							),
						},
					],
				},
			};
		}
		case "inapplicable": {
			if (inapplicableHolds(last, index, facts.criteria) && last.prerequisite !== null) {
				return {
					outcome: "DOES_NOT_APPLY",
					summary: last.summary,
					explanation,
					citations: last.citations,
					evidence: {
						inapplicability: {
							consulted: [...new Set(facts.sourceKinds(last.citations))],
							prerequisite: last.prerequisite,
							ruledOutBy: last.summary,
						},
					},
				};
			}
			return {
				outcome: "COULD_NOT_DETERMINE",
				summary: last.summary,
				explanation,
				citations: last.citations,
				evidence: {
					openQuestions: [
						{
							openQuestion: question.text.slice(0, CANDIDATE_LIMITS.openQuestionChars),
							wouldSettleIt: APPLICABILITY_UNSETTLED,
						},
					],
				},
			};
		}
	}
}

function locationOf(citation: Record<string, unknown>): AnswerCitation[] {
	const { path, side, startLine, endLine } = citation;
	if (typeof path !== "string" || typeof startLine !== "number") {
		return [];
	}
	return [
		{
			path,
			side: side === "OLD" || side === "NEW" ? side : null,
			startLine,
			endLine: typeof endLine === "number" ? endLine : startLine,
		},
	];
}

const STORED_ANSWER: Record<Answer, Uppercase<Answer>> = {
	yes: "YES",
	no: "NO",
	open: "OPEN",
	inapplicable: "INAPPLICABLE",
};

function stored(
	question: PracticeQuestion,
	answer: QuestionAnswer | null,
	corrected: boolean,
	refused: StoredAnswer["refused"],
): StoredAnswer {
	return {
		key: question.key,
		answer: refused === null && answer !== null ? STORED_ANSWER[answer.answer] : null,
		summary: refused === null ? (answer?.summary ?? null) : null,
		nextStep: refused === null ? (answer?.nextStep ?? null) : null,
		citations: refused === null ? (answer?.citations.flatMap(locationOf) ?? []) : [],
		corrected,
		refused,
	};
}

/**
 * Asks the questions in order. A missing or incomplete answer, or one whose derived result the host refuses, gets
 * the practice's one correction; a second such answer stops the review. The first answer that is not yes ends it, and
 * the result it decides is kept: a refusal to keep it spends the same correction.
 */
export async function reviewByQuestions(
	questions: readonly PracticeQuestion[],
	facts: PracticeFacts,
	port: QuestionPort,
): Promise<QuestionReview> {
	const answers: QuestionAnswer[] = [];
	const kept: StoredAnswer[] = [];
	let correctionLeft = true;
	for (const [index, question] of questions.entries()) {
		let correction: string | null = null;
		let corrected = false;
		for (;;) {
			const answer = await port.ask(question, index, answers, correction);
			const formatProblem =
				answer === null
					? `answer question ${index + 1} with ${ANSWER_TOOL}`
					: answerFormatProblem(answer);
			// The answer that ends the questions decides the result, so the host keeps it rather than only checking it.
			const last = answer !== null && (answer.answer !== "yes" || index === questions.length - 1);
			const submission =
				answer === null || formatProblem !== null
					? null
					: deriveSubmission(questions, [...answers, answer], facts);
			let refusal: KeepRefusal | null = null;
			if (submission !== null && last) {
				refusal = await port.keep(submission);
			} else if (submission !== null) {
				const reason = await port.check(submission);
				refusal = reason === null ? null : { reason, admission: false };
			}
			const problem = formatProblem ?? refusal?.reason ?? null;
			// Only the runtime's own check stops a review. Admission records why it refuses the draft it keeps.
			const admitted = problem === null || (!correctionLeft && refusal?.admission === true);
			if (admitted && answer !== null) {
				answers.push(answer);
				kept.push(stored(question, answer, corrected, null));
				break;
			}
			if (!correctionLeft) {
				kept.push(
					stored(question, answer, corrected, formatProblem === null ? "EVIDENCE" : "FORMAT"),
				);
				return {
					kind: "stopped",
					reason: formatProblem === null ? "unchecked-answer" : "off-format",
					answers: kept,
				};
			}
			correctionLeft = false;
			corrected = true;
			correction = problem;
		}
		if (answers[index]?.answer !== "yes") {
			break;
		}
	}
	return {
		kind: "result",
		submission: deriveSubmission(questions, answers, facts),
		answers: kept,
	};
}
