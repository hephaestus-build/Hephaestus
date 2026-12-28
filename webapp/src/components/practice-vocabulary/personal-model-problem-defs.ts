import { CircleDollarSignIcon, CircleOffIcon, GaugeIcon } from "lucide-react";

import type { PersonalAiModel } from "@/api/types.gen";
import type { StatusDefs } from "@/components/patterns/status/status-def";

export type PersonalModelProblem = NonNullable<PersonalAiModel["problem"]>;

/**
 * Why a model cannot answer questions outside a workspace. Stricter than `MODEL_READINESS_DEFS`: a
 * budget holds only if every rate and both limits are known, so each reason names what to enter.
 */
export const PERSONAL_MODEL_PROBLEM_DEFS: StatusDefs<PersonalModelProblem> = {
	DISABLED: {
		label: "Off",
		icon: CircleOffIcon,
		badgeVariant: "secondary",
		description: "This model or its connection is turned off, so it answers nothing.",
	},
	PRICE_INCOMPLETE: {
		label: "Price incomplete",
		icon: CircleDollarSignIcon,
		badgeVariant: "warning",
		description:
			"It answers nothing until it has all four rates, cache rates included, or is marked as having no cost.",
	},
	LIMITS_UNKNOWN: {
		label: "Limits missing",
		icon: GaugeIcon,
		badgeVariant: "warning",
		description: "It answers nothing until its context window and max output tokens are set.",
	},
};
