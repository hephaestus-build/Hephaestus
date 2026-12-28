import type { PeriodUsage } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Card, CardContent } from "@/components/ui/card";
import { Collapsible, CollapsibleSummary, CollapsibleContent } from "@/components/ui/collapsible";
import { Skeleton } from "@/components/ui/skeleton";
import { durationText } from "@/lib/dates";
import { formatCostUsd } from "@/lib/money";
import type { PanelState } from "@/lib/panel-state";
import type { ReviewTimingState } from "./ReviewTimeCard";

export type UsageState = PanelState<{ usage: PeriodUsage }>;
/** Independent medians and confirmed charges in the selected period. Each payer has its own total. */
export function WorkspaceResources({
	timing,
	usage,
}: {
	timing: ReviewTimingState;
	usage: UsageState;
}) {
	return (
		<Card size="sm">
			<CardContent className="@container">
				<div className="grid gap-5 @xl:grid-cols-2">
					<section aria-label="Review time" className="space-y-2">
						<h3 className="text-sm font-medium">Review time</h3>
						{timing.status === "error" && (
							<QueryErrorAlert title="We could not load review time" {...timing} />
						)}
						{(timing.status === "loading" || (timing.status === "ready" && timing.stale)) && (
							<Skeleton className="h-12 w-full" />
						)}
						{timing.status === "ready" && !timing.stale && (
							<dl className="grid grid-cols-2 gap-3">
								{(
									[
										["Median wait", timing.timing.queue],
										["Median model run", timing.timing.model],
									] as const
								).map(([label, stage]) => (
									<div key={label} className="flex flex-col-reverse">
										<dt className="text-sm text-muted-foreground">{label}</dt>
										<dd className="text-lg font-medium tabular-nums">
											{stage.medianSeconds === null
												? "Unmeasured"
												: durationText(stage.medianSeconds)}
										</dd>
									</div>
								))}
							</dl>
						)}
					</section>
					<section aria-label="AI spend" className="space-y-2">
						<h3 className="text-sm font-medium">AI spend</h3>
						{usage.status === "loading" && <Skeleton className="h-12 w-full" />}
						{usage.status === "error" && (
							<QueryErrorAlert title="We could not load spending" {...usage} />
						)}
						{usage.status === "ready" && <Spend usage={usage.usage} />}
					</section>
				</div>
			</CardContent>
		</Card>
	);
}
function Spend({ usage }: { usage: PeriodUsage }) {
	return (
		<>
			{usage.models.length === 0 && (
				<p className="text-sm text-muted-foreground">No usage recorded.</p>
			)}
			<div className="flex flex-wrap gap-x-8 gap-y-3">
				{usage.totals.map(({ funding, confirmedUsd: total, unmeasured: missing }) => (
					<div key={funding}>
						<p className="text-lg font-medium tabular-nums">
							{missing > 0 && total === 0 ? "Unavailable" : formatCostUsd(total)}
						</p>
						<p className="text-sm text-muted-foreground">
							{funding === "INSTANCE" ? "Shared models" : "Workspace models"}
							{missing > 0 ? ` · ${missing} unmeasured` : ""}
						</p>
					</div>
				))}
			</div>
			{usage.partialHistory && (
				<p className="text-sm text-muted-foreground">Earlier usage may have expired.</p>
			)}
			{usage.models.length > 0 && (
				<Collapsible>
					<CollapsibleSummary>Models and tokens</CollapsibleSummary>
					<CollapsibleContent className="text-sm">
						<ul className="divide-y">
							{usage.models.map((row) => (
								<li
									key={JSON.stringify([row.funding, row.model])}
									className="flex flex-wrap justify-between gap-2 py-2"
								>
									<span className="wrap-anywhere">
										{row.model ?? "Unknown model"} ·{" "}
										{row.funding === "INSTANCE" ? "Shared" : "Workspace"}
									</span>
									<span className="tabular-nums">
										{row.unmeasured > 0 && row.confirmedUsd === 0
											? "Unavailable"
											: formatCostUsd(row.confirmedUsd)}
										{row.unmeasured > 0 ? ` · ${row.unmeasured} unmeasured` : ""}
									</span>
									<span className="w-full text-muted-foreground tabular-nums">
										{row.inputTokens.toLocaleString()} input · {row.outputTokens.toLocaleString()}{" "}
										output tokens
									</span>
								</li>
							))}
						</ul>
					</CollapsibleContent>
				</Collapsible>
			)}
		</>
	);
}
