import type { WorkspaceLlmUsageReport } from "@/api/types.gen";
import type { Purse } from "@/modules/ai/usage/purse-defs";

import { budgetUsedPercent, purseCap } from "@/modules/ai/usage/usage-utils";
import { capState } from "./CapMeter";

export type UsageAlert =
	| { kind: "BUDGET_NOT_CHOSEN"; purse: Purse }
	| { kind: "NEAR_CAP"; purse: Purse; percent: number; spendUsd: number; capUsd: number }
	| { kind: "UNAVAILABLE_COST"; uses: number };

/** The own provider comes first: a workspace admin can act on that cap directly. */
const PURSE_ORDER: readonly Purse[] = ["OWN_PROVIDER", "SHARED"];

/**
 * The warnings that one workspace's usage report raises, in display order, for both consoles. A
 * paused purse raises no pace warning: each console says that it stopped in its own way. A budget
 * that nobody chose is a current setting, so only the current month, where it can be chosen, asks
 * for it. An upgrade's No limit raises no alert: it changes nothing, and the badge names it.
 */
export function usageAlerts(
	report: WorkspaceLlmUsageReport,
	isCurrentMonth: boolean,
): UsageAlert[] {
	const notChosen = PURSE_ORDER.flatMap((purse): UsageAlert[] =>
		isCurrentMonth && purseCap(report, purse).choice === "NOT_CHOSEN"
			? [{ kind: "BUDGET_NOT_CHOSEN", purse }]
			: [],
	);
	const nearCaps = PURSE_ORDER.flatMap((purse): UsageAlert[] => {
		const { spendUsd, capUsd, paused } = purseCap(report, purse);
		if (capUsd == null) {
			return [];
		}
		const percent = budgetUsedPercent(spendUsd, capUsd);
		if (capState(percent, paused, isCurrentMonth) !== "NEAR") {
			return [];
		}
		return [{ kind: "NEAR_CAP", purse, percent, spendUsd, capUsd }];
	});
	const { unpricedEventCount } = report;
	return [
		...notChosen,
		...nearCaps,
		...(unpricedEventCount > 0
			? [{ kind: "UNAVAILABLE_COST", uses: unpricedEventCount } satisfies UsageAlert]
			: []),
	];
}
