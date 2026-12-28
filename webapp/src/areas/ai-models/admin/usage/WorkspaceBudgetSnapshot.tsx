import { Link } from "@tanstack/react-router";
import { WalletIcon } from "lucide-react";
import { PURSE_DEFS } from "@/areas/ai-models/vocabulary/purse-defs";
import type { ReviewRange } from "@/areas/reviews/admin/practice-reviews/review-range";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { useNow } from "@/hooks/use-now";
import { formatCostUsd, formatCapUsd } from "@/lib/money";
import { CapMeter } from "./CapMeter";
import {
	formatMonthLabel,
	workspaceBudgetProjection,
	purseCap,
	pursesOf,
	unmeasuredOf,
	unmeasuredSpendText,
} from "./usage-utils";
import type { UsageView } from "./WorkspaceLlmUsagePage";

export function WorkspaceBudgetSnapshot({
	view: budget,
	range,
	workspaceSlug,
}: {
	view: UsageView;
	range?: ReviewRange;
	workspaceSlug: string;
}) {
	const now = useNow();
	if (budget.status === "loading") {
		return <Skeleton className="h-16 w-full" />;
	}
	if (budget.status === "error") {
		return <QueryErrorAlert title="We could not load this month’s budget" {...budget} />;
	}
	const { report } = budget;
	const title = (
		<>
			<WalletIcon aria-hidden className="size-4 text-muted-foreground" />
			Monthly budget
		</>
	);
	return (
		<div className="grid items-start gap-x-6 gap-y-3 py-4 text-sm tabular-nums @4xl:grid-cols-[11rem_minmax(0,1fr)]">
			<div className="flex flex-wrap items-center justify-between gap-1 @4xl:flex-col @4xl:items-start">
				<h3 className="flex items-center gap-2 font-semibold">
					<InlineLink
						tone="action"
						render={
							<Link
								params={{ workspaceSlug }}
								to="/w/$workspaceSlug/models/usage"
								search={{ range }}
							/>
						}
					>
						{title}
					</InlineLink>
				</h3>
				<span className="text-xs text-muted-foreground">{formatMonthLabel(report.month)}</span>
			</div>
			<div className="grid gap-x-8 gap-y-4 @2xl:grid-cols-2">
				{pursesOf(report).map((purse) => {
					const { label } = PURSE_DEFS[purse];
					const { spendUsd, capUsd, paused, choice, verdict } = purseCap(report, purse);
					const unmeasured = unmeasuredOf(report, purse);
					const pace = workspaceBudgetProjection(report, purse, new Date(now));
					const limit = choice === "NOT_CHOSEN" ? "Budget not set" : "No limit";
					return (
						<div key={purse} className="space-y-2">
							<div className="flex flex-wrap items-baseline justify-between gap-x-2">
								<span>{label}</span>
								<span>
									<strong className="font-medium">{formatCostUsd(spendUsd)}</strong>{" "}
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
							<div className="flex flex-wrap gap-x-2 text-xs text-muted-foreground empty:hidden">
								{paused && <strong>Paused</strong>}
								{verdict === "UNVERIFIABLE" && <span>Some costs are unavailable.</span>}
								{unmeasuredSpendText(unmeasured)}
								{pace && (
									<span>At this pace, {formatCostUsd(pace.projectedMonthEndUsd)} by month end</span>
								)}
							</div>
						</div>
					);
				})}
			</div>
		</div>
	);
}
