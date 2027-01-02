import type { ReviewCheckCounts } from "@/api/types.gen";
import { type StatusDef, statusValues } from "@/components/patterns/status/status-def";

import { NO_ANSWER_DEFS, optionDef } from "@/domain/reviews/check-answer";

/**
 * Each way that a Check is counted, in the order that every list and bar shows. A question without
 * an expectation has answers that are neither met nor not met.
 */
export const CHECK_COUNT_DEFS: Record<keyof ReviewCheckCounts, StatusDef> = {
	met: optionDef({ key: "met", label: "Met", interpretation: "MET" }),
	partlyMet: optionDef({ key: "partlyMet", label: "Partly met", interpretation: "PARTLY_MET" }),
	notMet: optionDef({ key: "notMet", label: "Not met", interpretation: "NOT_MET" }),
	answered: optionDef({
		key: "answered",
		label: "Answered",
		description: "The question has an answer, and the workspace expects no particular one.",
	}),
	doesNotApply: NO_ANSWER_DEFS.NOT_APPLICABLE,
	couldNotDetermine: NO_ANSWER_DEFS.INCONCLUSIVE,
};

export type CheckCount = keyof typeof CHECK_COUNT_DEFS;

export const CHECK_COUNTS = statusValues(CHECK_COUNT_DEFS);
