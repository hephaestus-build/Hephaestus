import { Jump } from "@/stories/navigation/journey";

import { PURSE_DEFS } from "@/areas/ai-models/vocabulary/purse-defs";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Skeleton } from "@/components/ui/skeleton";
import { formatCapUsd, formatCostUsd } from "@/lib/money";

import { CapMeter } from "@/areas/ai-models/admin/usage/CapMeter";
import { formatMonthLabel, purseCap, pursesOf } from "@/areas/ai-models/admin/usage/usage-utils";
import type { UsageView } from "@/areas/ai-models/admin/usage/WorkspaceLlmUsagePage";

/** This month's budget in one line for each payer. `WorkspaceBudgetSnapshot` has the pace and the gaps. */
export function WorkspaceBudgetLines({ view }: { view: UsageView }) {
	if (view.status === "loading") {
		return <Skeleton className="h-16 w-full" />;
	}
	if (view.status === "error") {
		return <QueryErrorAlert title="We could not load this month’s budget" {...view} />;
	}
	const { report } = view;
	return (
		<div className="grid gap-2 text-sm tabular-nums">
			<h4 className="text-xs text-muted-foreground">
				<Jump to="AI models">Budget for {formatMonthLabel(report.month)}</Jump>
			</h4>
			{pursesOf(report).map((purse) => {
				const { label } = PURSE_DEFS[purse];
				const { spendUsd, capUsd, paused, choice } = purseCap(report, purse);
				const limit = choice === "NOT_CHOSEN" ? "budget not set" : "no limit";
				return (
					<div key={purse} className="grid gap-1">
						<div className="flex flex-wrap items-baseline justify-between gap-x-2">
							<span className="text-muted-foreground">
								{label}
								{paused && <strong className="font-medium text-destructive"> · Paused</strong>}
							</span>
							<span>
								<strong className="font-semibold">{formatCostUsd(spendUsd)}</strong>{" "}
								{capUsd === undefined ? `· ${limit}` : `of ${formatCapUsd(capUsd)}`}
							</span>
						</div>
						{capUsd !== undefined && (
							<CapMeter
								label={`${label} budget used`}
								spendUsd={spendUsd}
								capUsd={capUsd}
								paused={paused}
							/>
						)}
					</div>
				);
			})}
		</div>
	);
}
