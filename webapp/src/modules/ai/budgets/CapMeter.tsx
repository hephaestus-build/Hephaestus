import type { ReactNode } from "react";

import { Progress, ProgressIndicator, ProgressTrack } from "@/components/ui/progress";
import { formatCapUsd, formatCostUsd } from "@/lib/money";
import type { CapState } from "@/modules/ai/budgets/cap-state-defs";

import { BUDGET_WARN_PERCENT, budgetUsedPercent } from "@/modules/ai/usage/usage-utils";

// Caps compare current limits; a past month cannot establish the current cap state.
export function capState(
	percent: number | undefined,
	paused: boolean,
	isCurrentMonth: boolean,
): Extract<CapState, "PAUSED" | "NEAR"> | null {
	if (!isCurrentMonth) {
		return null;
	}
	if (paused) {
		return "PAUSED";
	}
	return percent != null && percent >= BUDGET_WARN_PERCENT ? "NEAR" : null;
}

export interface CapMeterProps {
	spendUsd: number;
	capUsd: number;
	/** Share of the cap consumed. May exceed 100; the bar clamps, the announcement does not. */
	percent?: number;
	paused: boolean;
	/** Accessible name, distinct per meter: "Shared-model budget used", "Provider cap used by Acme". */
	label: string;
}

/**
 * The bar is all this owns — layout and the caption belong to the surface — but the tone, the
 * clamping and the announcement must not diverge between the surfaces that show a cap.
 */
export function CapMeter({
	spendUsd,
	capUsd,
	percent = budgetUsedPercent(spendUsd, capUsd),
	paused,
	label,
}: CapMeterProps): ReactNode {
	const value = Math.min(Math.max(percent, 0), 100);
	const rounded = Math.round(percent);
	// Comma, not an em-dash: screen readers render an em-dash inconsistently, and some spell it out.
	const valueText = `${rounded}% used, ${formatCostUsd(spendUsd)} of ${formatCapUsd(capUsd)}`;
	let tone = "bg-foreground";
	if (paused || percent >= 100) {
		tone = "bg-destructive";
	} else if (percent >= BUDGET_WARN_PERCENT) {
		tone = "bg-warning";
	}

	return (
		<Progress value={value} aria-label={label} getValueLabel={() => valueText} className="w-full">
			<ProgressTrack className="h-1.5">
				<ProgressIndicator className={tone} />
			</ProgressTrack>
		</Progress>
	);
}
