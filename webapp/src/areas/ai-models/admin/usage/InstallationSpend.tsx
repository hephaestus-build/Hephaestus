import type { InstallationUsage } from "@/api/types.gen";
import { Section } from "@/components/patterns/page/Section";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { formatCapUsd, formatCostUsd } from "@/lib/money";
import { CapMeter } from "./CapMeter";
import { formatDayLabel, unmeasuredSpendText } from "./usage-utils";

export function InstallationSpend({
	usage,
	isCurrentMonth,
}: {
	usage: InstallationUsage;
	isCurrentMonth: boolean;
}) {
	const { monthlyBudgetUsd: limit, confirmedCostUsd: spend, resetsAt } = usage;
	const unmeasured = unmeasuredSpendText(usage.unmeasured);
	const choice = usage.choice === "NOT_CHOSEN" ? "No budget chosen" : "No limit";
	return (
		<Section title="Installation budget" description="Model tests and product feedback drafts">
			<DescriptionList>
				<DescriptionListRow label="Confirmed spend">
					<div className="space-y-2 tabular-nums">
						<p>{formatCostUsd(spend)}</p>
						{isCurrentMonth && limit !== undefined && limit > 0 && (
							<CapMeter
								label="Installation budget used"
								spendUsd={spend}
								capUsd={limit}
								paused={spend >= limit}
							/>
						)}
						{unmeasured != null && <p className="text-xs text-muted-foreground">{unmeasured}</p>}
						{usage.unknown && <p className="text-sm text-warning">Some calls have no price.</p>}
					</div>
				</DescriptionListRow>
				<DescriptionListRow label="Current monthly limit">
					{limit === undefined ? choice : formatCapUsd(limit)}
				</DescriptionListRow>
				{isCurrentMonth && resetsAt && (
					<DescriptionListRow label="Next reset">
						{formatDayLabel(resetsAt)} (UTC)
					</DescriptionListRow>
				)}
			</DescriptionList>
		</Section>
	);
}
