import {
	CircleCheckIcon,
	CircleDashedIcon,
	CircleDotIcon,
	CircleHelpIcon,
	ContrastIcon,
	RulerIcon,
	WrenchIcon,
} from "lucide-react";

import type { Interpretation } from "@/api/types.gen";
import { definitionFor, type StatusDef } from "@/components/patterns/status/status-def";
import { formatNumber } from "@/lib/numbers";

/** One answer that a criterion allows: the two of a decision, a level of a rubric, or a category. */
export interface AnswerOption {
	key: string;
	label: string;
	/** What the work shows at this option, in the words of the question. A rubric gives one for each level. */
	description?: string;
	/** How the option stands to what the workspace expects. A question without an expectation has none. */
	interpretation?: Interpretation;
}

/** A singular and a plural, for a count in a sentence. */
export interface CountNoun {
	one: string;
	many: string;
}

export type CheckAnswerValue =
	| { form: "decision" | "rubric" | "category"; option: AnswerOption }
	| {
			form: "measurement";
			value: number;
			/** What the value is counted out of: "1 of 12". */
			of?: number;
			/** The unit as the question declares it: "review threads". */
			unit: string;
	  };

/**
 * What a Check says. Only `ANSWERED` is an answer. The other two say why there is none, and a
 * surface never shows them as a problem.
 */
export type CheckResult =
	| { status: "ANSWERED"; answer: CheckAnswerValue }
	| { status: "NOT_APPLICABLE" }
	| { status: "INCONCLUSIVE"; reason: string }
	/** A newer server can send a status that this version does not know. */
	| { status: "UNKNOWN" };

/** Why a Check could not be determined. The list is closed. */
export const INCONCLUSIVE_REASONS = {
	NOT_ENOUGH_EVIDENCE: "There was not enough evidence to answer.",
	EVALUATORS_DISAGREE: "The evaluations gave different answers, so there is no answer.",
	BELOW_THRESHOLD: "The answer was not sure enough to stand.",
	REFUSED: "The model declined to answer.",
};

/** Why a Check has no answer. A reason that this version does not know has no words. */
export function inconclusiveReason(reason: string): string | undefined {
	return definitionFor(INCONCLUSIVE_REASONS, reason, undefined);
}

export type NoAnswer = Exclude<CheckResult["status"], "ANSWERED" | "UNKNOWN">;

export const NO_ANSWER_DEFS: Record<NoAnswer, StatusDef> = {
	NOT_APPLICABLE: {
		label: "Does not apply",
		icon: CircleDashedIcon,
		badgeVariant: "outline",
		description:
			"Nothing in this work calls for this question. It is no answer and counts for nothing.",
	},
	INCONCLUSIVE: {
		label: "Could not determine",
		icon: CircleHelpIcon,
		badgeVariant: "outline",
		description:
			"Hephaestus could not settle the question. It is no answer and counts for nothing.",
	},
};

const INTERPRETATION_LOOK = {
	MET: { icon: CircleCheckIcon, badgeVariant: "success" },
	PARTLY_MET: { icon: ContrastIcon, badgeVariant: "warning" },
	NOT_MET: { icon: WrenchIcon, badgeVariant: "warning" },
} as const satisfies Record<string, Pick<StatusDef, "icon" | "badgeVariant">>;

const NEUTRAL_LOOK = { icon: CircleDotIcon, badgeVariant: "secondary" } as const;

/** The look of an option: its tone comes only from the interpretation that its author declared. */
export function optionDef({ label, description, interpretation }: AnswerOption): StatusDef {
	const look =
		interpretation === undefined
			? NEUTRAL_LOOK
			: definitionFor(INTERPRETATION_LOOK, interpretation, NEUTRAL_LOOK);
	return { ...look, label, description: description ?? label };
}

export function countOf(count: number, noun: CountNoun): string {
	return `${formatNumber(count)} ${count === 1 ? noun.one : noun.many}`;
}

/**
 * "Review threads: 1 of 12". The question declares one form of the unit, so the number stands after
 * it and a value of 1 reads right. A measurement has no interpretation: it is a quantity, never a
 * judgement.
 */
export function measurementText({
	value,
	of,
	unit,
}: Extract<CheckAnswerValue, { form: "measurement" }>): string {
	const amount =
		of === undefined ? formatNumber(value) : `${formatNumber(value)} of ${formatNumber(of)}`;
	return `${unit.charAt(0).toUpperCase()}${unit.slice(1)}: ${amount}`;
}

/** The badge of a Check: the chosen option, the measured value, or why there is no answer. */
export function resultDef(result: CheckResult): StatusDef {
	if (result.status !== "ANSWERED") {
		return definitionFor(NO_ANSWER_DEFS, result.status);
	}
	const { answer } = result;
	if (answer.form === "measurement") {
		const label = measurementText(answer);
		return { label, icon: RulerIcon, badgeVariant: "secondary", description: label };
	}
	return optionDef(answer.option);
}
