import type { StoredAnswer } from "./pi-question-review.ts";
import type { RequiredSourceTrace } from "./pi-runner.ts";
import type { Candidate, Outcome } from "./work/practice-scripts/lib/core/contract.ts";
import type { Receipts } from "./work/practice-scripts/lib/core/evidence-reader.ts";
import type { UnratedReason } from "./work/practice-scripts/lib/core/practice-script.ts";

/** How many reviews one practice of a team's work can take: two, and a third when their outcomes differ. */
export const TEAM_PASSES = 3;

/** The result when the passes settled no outcome and none of them said that it could not determine one. */
export const PASSES_UNSETTLED = {
	summary: "Hephaestus came to different answers on this practice.",
	explanation:
		"Hephaestus checked this work more than once for this practice and came to different answers. So it makes no claim about this practice here.",
	openQuestion: "Does this work meet the practice?",
	wouldSettleIt: "Someone who knows the work compares it with the practice.",
} as const;

/** A pass that ended with a result, and what it recorded. */
export interface AcceptedPass {
	/** Its place in the order of the passes, from 1. */
	number: number;
	candidate: Candidate;
	reads: Receipts;
	sources: RequiredSourceTrace[] | undefined;
	answers: StoredAnswer[] | undefined;
}

/** runner-debug.json's account of the passes of one practice: closed codes only, never their text. */
export interface ReviewPassesTrace {
	practice: string;
	passes: ({ outcome: Outcome } | { noResult: UnratedReason | "error" })[];
	/** The pass whose result was kept, "runner" for {@link PASSES_UNSETTLED}, or null when the practice has none. */
	kept: number | "runner" | null;
	end:
		| "same_outcome"
		| "majority"
		| "first_pass_failed"
		| "second_pass_failed"
		| "third_pass_failed"
		| "three_outcomes";
}

/** The team kinds of `ItemKind`: each value starts with this. */
const TEAM_KIND_PREFIX = "team.";

/** How the review ends when the pass with this number gives no result. */
export function failedEnd(number: number): ReviewPassesTrace["end"] {
	if (number === 1) {
		return "first_pass_failed";
	}
	return number === 2 ? "second_pass_failed" : "third_pass_failed";
}

export function isTeamWork(itemKind: string): boolean {
	return itemKind.startsWith(TEAM_KIND_PREFIX);
}

/** The first pass whose outcome another pass shares. */
export function agreedPass(passes: readonly AcceptedPass[]): AcceptedPass | undefined {
	return passes.find(({ number, candidate }) =>
		passes.some(
			(other) => other.number !== number && other.candidate.outcome === candidate.outcome,
		),
	);
}

/**
 * The cautious result of passes that agree on nothing. A pass that could not determine the outcome is kept whole. Else
 * the runner states its own result, which takes one citation and the coverage of the pass that holds it, and no text.
 */
export function unsettledPass(passes: readonly AcceptedPass[]): {
	pass: AcceptedPass;
	kept: number | "runner";
} {
	const undetermined = passes.find(({ candidate }) => candidate.outcome === "COULD_NOT_DETERMINE");
	if (undetermined !== undefined) {
		return { pass: undetermined, kept: undetermined.number };
	}
	// Two outcomes that differ hold one beside NOT_MET, and the contract asks each of those for a citation.
	const cited = passes.find(({ candidate }) => candidate.citations.length > 0);
	const citation = cited?.candidate.citations[0];
	if (cited === undefined || citation === undefined) {
		throw new Error("no pass cites a place, and the contract asks every result for one");
	}
	const { summary, explanation, openQuestion, wouldSettleIt } = PASSES_UNSETTLED;
	return {
		pass: {
			...cited,
			candidate: {
				outcome: "COULD_NOT_DETERMINE",
				summary,
				explanation,
				citations: [citation],
				evidence: { openQuestions: [{ openQuestion, wouldSettleIt }] },
				coverage: cited.candidate.coverage,
			},
			answers: undefined,
		},
		kept: "runner",
	};
}
