import {
	CircleAlertIcon,
	CircleDashedIcon,
	CirclePauseIcon,
	GaugeIcon,
	InfinityIcon,
} from "lucide-react";

import type { StatusDefs } from "@/components/patterns/status/status-def";

import type { Purse } from "@/modules/ai/usage/purse-defs";

/** The last two are the budget choices that no person made (`llm-cost-vocabulary.mdx` Rule 13). */
export type CapState =
	| "PAUSED"
	| "NEAR"
	| "UNPRICED"
	| "NOT_CHOSEN"
	| "NO_LIMIT_NOT_CHOSEN_BY_PERSON";

function capStateDefs(limit: "budget" | "cap", chooser: string): StatusDefs<CapState> {
	return {
		PAUSED: {
			label: "Paused",
			icon: CirclePauseIcon,
			badgeVariant: "destructive",
			description: `New calls on these models wait until the ${limit} is raised or the month ends.`,
		},
		NEAR: {
			label: `Near the ${limit}`,
			icon: GaugeIcon,
			badgeVariant: "warning",
			description: `Most of this month’s ${limit} is used.`,
		},
		UNPRICED: {
			label: "Unavailable cost",
			icon: CircleAlertIcon,
			badgeVariant: "warning",
			description:
				"A rate is missing or a measurement is unverified, so real spend may be higher than shown.",
		},
		NOT_CHOSEN: {
			label: "Not chosen",
			icon: CircleDashedIcon,
			badgeVariant: "warning",
			description: `Nobody has chosen this ${limit} yet, so paid models wait. ${chooser} chooses an amount or No limit.`,
		},
		NO_LIMIT_NOT_CHOSEN_BY_PERSON: {
			label: "No limit (not chosen by a person)",
			icon: InfinityIcon,
			badgeVariant: "outline",
			description: `An upgrade kept this ${limit} without a limit. ${chooser} confirms No limit or sets an amount.`,
		},
	};
}

/**
 * The host's limit is a budget and the workspace's own is a cap (`llm-cost-vocabulary.mdx` Rule 3). An organization
 * admin chooses the budget, and a workspace admin chooses the cap.
 */
export const CAP_STATE_DEFS = {
	SHARED: capStateDefs("budget", "An organization admin"),
	OWN_PROVIDER: capStateDefs("cap", "A workspace admin"),
} satisfies Record<Purse, StatusDefs<CapState>>;
