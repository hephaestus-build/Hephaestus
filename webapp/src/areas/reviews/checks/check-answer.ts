import {
	CircleCheckIcon,
	CircleDashedIcon,
	CircleDotIcon,
	CircleHelpIcon,
	RulerIcon,
	WrenchIcon,
} from "lucide-react";

import { definitionFor, type StatusDef } from "@/components/patterns/status/status-def";
import { formatNumber } from "@/lib/numbers";

/** How the author of a criterion said that an option reads. An option without a reading is neither. */
export type AnswerReading = "STRENGTH" | "NEEDS_WORK";

/** One answer that a criterion allows: the two of a decision, a level of a rubric, or a category. */
export interface AnswerOption {
	key: string;
	label: string;
	/** What the work shows at this option, in the words of the criterion. A rubric gives one for each level. */
	anchor?: string;
	readsAs?: AnswerReading;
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
	| { status: "INCONCLUSIVE"; missing: string };

export type NoAnswer = Exclude<CheckResult["status"], "ANSWERED">;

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
			"The evidence that Hephaestus could read did not settle the question. It is no answer and counts for nothing.",
	},
};

const READING_LOOK = {
	STRENGTH: { icon: CircleCheckIcon, badgeVariant: "success" },
	NEEDS_WORK: { icon: WrenchIcon, badgeVariant: "warning" },
} as const satisfies Record<AnswerReading, Pick<StatusDef, "icon" | "badgeVariant">>;

const NEUTRAL_LOOK = { icon: CircleDotIcon, badgeVariant: "secondary" } as const;

/** The look of an option: its tone comes only from the reading that its author declared. */
export function optionDef({ label, anchor, readsAs }: AnswerOption): StatusDef {
	const look = readsAs === undefined ? NEUTRAL_LOOK : READING_LOOK[readsAs];
	return { ...look, label, description: anchor ?? label };
}

export function countOf(count: number, noun: CountNoun): string {
	return `${formatNumber(count)} ${count === 1 ? noun.one : noun.many}`;
}

/** "1 of 12 review threads". A measurement has no reading: it is a quantity, never a judgement. */
export function measurementText({
	value,
	of,
	unit,
}: Extract<CheckAnswerValue, { form: "measurement" }>): string {
	const amount =
		of === undefined ? formatNumber(value) : `${formatNumber(value)} of ${formatNumber(of)}`;
	return `${amount} ${unit}`;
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
