import type { WorkCheck } from "@/api/types.gen";
import {
	definitionFor,
	isKnownValue,
	type StatusDef,
	statusValues,
} from "@/components/patterns/status/status-def";
import type { ItemAnswer } from "@/domain/items/ItemReview";
import type { OutcomeStripSlot } from "@/domain/reviews/OutcomeStrip";

import {
	inconclusiveReason,
	NO_ANSWER_DEFS,
	optionDef,
	resultDef,
} from "@/domain/reviews/check-answer";
import { resultOfQuestion } from "@/modules/reviews/checks/review-answers";

/** The server counts an answer by its interpretation, and by its status when it has none. */
const COUNT_DEFS = {
	NOT_MET: optionDef({ key: "NOT_MET", label: "Not met", interpretation: "NOT_MET" }),
	PARTLY_MET: optionDef({ key: "PARTLY_MET", label: "Partly met", interpretation: "PARTLY_MET" }),
	MET: optionDef({ key: "MET", label: "Met", interpretation: "MET" }),
	ANSWERED: optionDef({ key: "ANSWERED", label: "Answered" }),
	...NO_ANSWER_DEFS,
} satisfies Record<string, StatusDef>;

/** The counts of a review in one order, because the server sends them in none. */
export function answerSlots(counts: Readonly<Record<string, number>>): OutcomeStripSlot[] {
	const keys = [
		...statusValues(COUNT_DEFS),
		...Object.keys(counts).filter((key) => !isKnownValue(COUNT_DEFS, key)),
	];
	return keys.map((key) => ({
		key,
		count: counts[key] ?? 0,
		def: definitionFor(COUNT_DEFS, key),
	}));
}

function groupOf({ status, interpretation }: WorkCheck): ItemAnswer["group"] {
	if (status === "NOT_APPLICABLE") {
		return "DOES_NOT_APPLY";
	}
	if (
		status === "INCONCLUSIVE" ||
		interpretation === "NOT_MET" ||
		interpretation === "PARTLY_MET"
	) {
		return "TO_LOOK_AT";
	}
	return interpretation === "MET" ? "AS_EXPECTED" : "ANSWERED";
}

export function itemAnswer(check: WorkCheck): ItemAnswer {
	const { checkId, question, explanation } = check;
	const result = resultOfQuestion(check);
	return {
		checkId,
		question,
		result: resultDef(result),
		note: result.status === "INCONCLUSIVE" ? inconclusiveReason(result.reason) : undefined,
		group: groupOf(check),
		explanation,
	};
}
