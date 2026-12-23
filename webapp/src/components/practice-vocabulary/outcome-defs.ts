import { CircleCheckIcon, CircleDashedIcon, CircleHelpIcon, WrenchIcon } from "lucide-react";
import type { ResultList } from "@/api/types.gen";
import { definitionFor, type StatusDef, type StatusDefs } from "@/components/common/status-def";

export type Outcome = ResultList["outcome"];
export const OUTCOME_DEFS: StatusDefs<Outcome> = {
	MET: {
		label: "Met",
		icon: CircleCheckIcon,
		badgeVariant: "success",
		description: "This review found no problem in what it read.",
	},
	NOT_MET: {
		label: "Not met",
		icon: WrenchIcon,
		badgeVariant: "destructive",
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

/** Met on an observation that a later review kept: that review did not judge it again. */
export const KEPT_MET_DEF: StatusDef = {
	...OUTCOME_DEFS.MET,
	description: "An earlier review found no problem in what it read.",
};

export function outcomeCountNoun(outcome: Outcome, count: number): string {
	const label = definitionFor(OUTCOME_DEFS, outcome).label.toLowerCase();
	return `${label} ${count === 1 ? "observation" : "observations"}`;
}

export function problemCount(count: number): string {
	return `${count} ${count === 1 ? "problem" : "problems"}`;
}

export function outcomeLabel(outcome: Outcome, problems: number | undefined): string {
	const { label } = definitionFor(OUTCOME_DEFS, outcome);
	return outcome === "NOT_MET" && problems !== undefined && problems > 0
		? `${label} · ${problemCount(problems)}`
		: label;
}
