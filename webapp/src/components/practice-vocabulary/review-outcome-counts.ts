import type { ReactElement } from "react";
import type { ResultList, ReviewResultCounts } from "@/api/types.gen";
import { definitionFor } from "@/components/patterns/status/status-def";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";

const OUTCOMES = [
	{ key: "met", value: "MET" },
	{ key: "notMet", value: "NOT_MET" },
	{ key: "couldNotDetermine", value: "COULD_NOT_DETERMINE" },
	{ key: "doesNotApply", value: "DOES_NOT_APPLY" },
] as const;

export function outcomeSlots(
	counts: ReviewResultCounts,
	link?: (outcome: OutcomeFilter) => ReactElement | undefined,
) {
	return OUTCOMES.map(({ key, value }) => ({
		key,
		count: counts[key],
		def: definitionFor(OUTCOME_DEFS, value),
		link: link?.(value),
	}));
}

export type OutcomeFilter = (typeof OUTCOMES)[number]["value"];

export function countReviewOutcomes(
	results: readonly Pick<ResultList, "outcome">[],
): ReviewResultCounts {
	return {
		met: results.filter(({ outcome }) => outcome === "MET").length,
		notMet: results.filter(({ outcome }) => outcome === "NOT_MET").length,
		couldNotDetermine: results.filter(({ outcome }) => outcome === "COULD_NOT_DETERMINE").length,
		doesNotApply: results.filter(({ outcome }) => outcome === "DOES_NOT_APPLY").length,
	};
}

export function hasReviewOutcome(counts: ReviewResultCounts | null) {
	return counts !== null && Object.values(counts).some((amount) => amount > 0);
}
