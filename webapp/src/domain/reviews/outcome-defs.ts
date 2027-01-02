import {
	CircleCheckIcon,
	CircleDashedIcon,
	CircleHelpIcon,
	CircleOffIcon,
	WrenchIcon,
} from "lucide-react";
import type { CheckList, TrialOutcome } from "@/api/types.gen";
import {
	definitionFor,
	type StatusDef,
	type StatusDefs,
} from "@/components/patterns/status/status-def";

export type Outcome = CheckList["outcome"];
export const OUTCOME_DEFS: StatusDefs<Outcome> = {
	MET: {
		label: "Met",
		icon: CircleCheckIcon,
		badgeVariant: "success",
		description: "The applicable practice standard is met in the reviewed evidence.",
	},
	NOT_MET: {
		label: "Not met",
		icon: WrenchIcon,
		badgeVariant: "warning",
		description: "The applicable practice standard is not met in the reviewed evidence.",
	},
	DOES_NOT_APPLY: {
		label: "Does not apply",
		icon: CircleDashedIcon,
		badgeVariant: "secondary",
		description: "Nothing in this work calls for this practice.",
	},
	COULD_NOT_DETERMINE: {
		label: "Could not determine",
		icon: CircleHelpIcon,
		badgeVariant: "secondary",
		description:
			"The review read the evidence, and a question it names stayed open, so it did not decide whether the practice standard is met.",
	},
};

export function outcomeCountNoun(outcome: Outcome, count: number): string {
	const label = definitionFor(OUTCOME_DEFS, outcome).label.toLowerCase();
	return `${label} ${count === 1 ? "check" : "checks"}`;
}

export function problemCount(count: number): string {
	return `${count} ${count === 1 ? "problem" : "problems"}`;
}

export function trialSummary({ summary, detailWithheldReason }: TrialOutcome): string {
	if (detailWithheldReason === "SOURCE_REMOVED") {
		return "The work was removed, so the details are hidden.";
	}
	if (detailWithheldReason === "ACCESS_REQUIRED") {
		return "You need access to the work to see the details.";
	}
	return summary || "Details are not available right now.";
}

export function outcomeLabel(outcome: Outcome, problems: number | undefined): string {
	const { label } = definitionFor(OUTCOME_DEFS, outcome);
	return outcome === "NOT_MET" && problems !== undefined && problems > 0
		? `${label} · ${problemCount(problems)}`
		: label;
}

export function checkOutcomeDef(outcome: Outcome, problems: number | undefined): StatusDef {
	return { ...definitionFor(OUTCOME_DEFS, outcome), label: outcomeLabel(outcome, problems) };
}

/** A check that ended without a result. It is never an outcome. */
export const NOT_REVIEWED_DEF = {
	label: "Not reviewed",
	icon: CircleOffIcon,
	badgeVariant: "outline",
	description: "This review recorded no result for the practice.",
} as const;
